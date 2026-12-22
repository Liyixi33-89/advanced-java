package dev.growth.scheduler.coordination;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * S-P1 Leader 选举：使用 etcd v3 HTTP 网关的 Lease + KV Txn（CAS）。
 * - campaign：grant lease → 事务 compare create_revision==0 时写入 leader key；
 * - 成功返回 fenceToken = 写入后的 mod_revision（单调递增，用于存储侧 fencing）；
 * - keepAlive：租约续期；resign：撤销租约并释放 leader key；
 * - 只依赖 JDK HttpClient，不引入 etcd 客户端依赖。
 */
@Component
public class EtcdLeaderElector {
    private final String endpoints;
    private final String leaderKey;
    private final long ttlSeconds;
    private final HttpClient http;
    private final ObjectMapper json = new ObjectMapper();

    private volatile long leaseId;
    private volatile String nodeId;
    private volatile boolean leader;
    private volatile long fenceToken;

    public EtcdLeaderElector(@Value("${scheduler.etcd.endpoints:http://127.0.0.1:2379}") String endpoints,
                             @Value("${scheduler.etcd.leader-key:/scheduler/leader}") String leaderKey,
                             @Value("${scheduler.etcd.lease-ttl-seconds:5}") long ttlSeconds) {
        this.endpoints = endpoints;
        this.leaderKey = leaderKey;
        this.ttlSeconds = ttlSeconds;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    }

    public String endpoints() {
        return endpoints;
    }

    /** 尝试竞选 Leader；成功返回 fenceToken（>0），失败返回 0。 */
    public synchronized long campaign(String nodeId) {
        try {
            long lease = grantLease();
            String key = b64(leaderKey);
            Map<String, Object> compare = Map.of("result", "EQUAL", "target", "CREATE", "key", key,
                    "create_revision", "0");
            Map<String, Object> put = new LinkedHashMap<>();
            put.put("key", key);
            put.put("value", b64(nodeId));
            put.put("lease", String.valueOf(lease));
            Map<String, Object> txn = new LinkedHashMap<>();
            txn.put("compare", java.util.List.of(compare));
            txn.put("success", java.util.List.of(Map.of("request_put", put)));
            txn.put("failure", java.util.List.of());
            JsonNode resp = post("/v3/kv/txn", txn);
            boolean succeeded = resp.path("succeeded").asBoolean(false);
            if (!succeeded) {
                revokeLease(lease);
                return 0;
            }
            // txn 响应 header 只有 revision，没有 mod_revision：用 range 读回该 key 的 mod_revision 作为 fenceToken
            long modRevision = 0;
            try {
                JsonNode range = post("/v3/kv/range", Map.of("key", key));
                JsonNode kvs = range.path("kvs");
                if (kvs.isArray() && kvs.size() > 0) {
                    modRevision = kvs.get(0).path("mod_revision").asLong(0);
                }
            } catch (Exception ignored) {
                // fall through with 0
            }
            this.leaseId = lease;
            this.nodeId = nodeId;
            this.leader = true;
            this.fenceToken = modRevision;
            return modRevision;
        } catch (Exception e) {
            this.leader = false;
            this.fenceToken = 0;
            return 0;
        }
    }

    /** 租约续期：返回 true 表示仍是 Leader。 */
    public synchronized boolean keepAlive() {
        if (leaseId == 0) {
            return false;
        }
        try {
            Map<String, Object> body = Map.of("ID", String.valueOf(leaseId));
            JsonNode resp = post("/v3/lease/keepalive", body);
            JsonNode result = resp.path("result");
            long ttl = Long.parseLong(result.path("TTL").asText("0"));
            if (ttl <= 0) {
                this.leader = false;
                return false;
            }
            return true;
        } catch (Exception e) {
            this.leader = false;
            return false;
        }
    }

    public synchronized void resign() {
        if (leaseId != 0) {
            revokeLease(leaseId);
        }
        leaseId = 0;
        leader = false;
        fenceToken = 0;
    }

    /** 查询当前 Leader 节点 id（无则空串）。 */
    public String currentLeader() {
        try {
            JsonNode resp = post("/v3/kv/range", Map.of("key", b64(leaderKey)));
            JsonNode kvs = resp.path("kvs");
            if (kvs.isArray() && kvs.size() > 0) {
                return new String(Base64.getDecoder().decode(kvs.get(0).path("value").asText("")), StandardCharsets.UTF_8);
            }
            return "";
        } catch (Exception e) {
            return "";
        }
    }

    /** 查询 leader key 的 mod_revision（最新 fence token）。 */
    public long currentFenceToken() {
        try {
            JsonNode resp = post("/v3/kv/range", Map.of("key", b64(leaderKey)));
            JsonNode kvs = resp.path("kvs");
            if (kvs.isArray() && kvs.size() > 0) {
                return kvs.get(0).path("mod_revision").asLong(0);
            }
            return 0;
        } catch (Exception e) {
            return 0;
        }
    }

    public boolean isLeader(String nodeId) {
        return leader && nodeId != null && nodeId.equals(this.nodeId);
    }

    public long fenceToken() {
        return fenceToken;
    }

    public String nodeId() {
        return nodeId;
    }

    private long grantLease() throws Exception {
        JsonNode resp = post("/v3/lease/grant", Map.of("TTL", String.valueOf(ttlSeconds)));
        return Long.parseLong(resp.path("ID").asText("0"));
    }

    private void revokeLease(long leaseId) {
        try {
            post("/v3/lease/revoke", Map.of("ID", String.valueOf(leaseId)));
        } catch (Exception ignored) {
            // best-effort
        }
    }

    private JsonNode post(String path, Object body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(endpoints + path))
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(5))
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body), StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() >= 400) {
            throw new IllegalStateException("etcd http " + response.statusCode() + ": " + response.body());
        }
        return json.readTree(response.body());
    }

    private static String b64(String value) {
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }
}