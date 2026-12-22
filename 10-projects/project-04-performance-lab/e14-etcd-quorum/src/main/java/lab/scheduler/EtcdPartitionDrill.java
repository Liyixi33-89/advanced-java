package lab.scheduler;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * E14 多节点 etcd 分区演练（3 节点 etcd v3.5.17 集群）；自包含实现（不依赖其他模块类，仅 JDK HttpClient）。
 * 验证：
 * 1. 3 节点健康、members=3；
 * 2. kill node1 → 2/3 多数派仍可选举 Leader（campaign 成功）并写入；
 * 3. 再 kill node2 → 1/3 失去 quorum：写入与选举失败（campaign 返回 0），验证「少数派不可写」；
 * 4. 重启 node1、node2 → quorum 恢复，选举再次成功。
 * 依赖外部脚本 verify-e14-etcd-quorum.ps1 启动 3 节点；不伪造结果。
 */
public final class EtcdPartitionDrill {
    private static final String ENDPOINTS = System.getProperty("etcd.endpoints",
            "http://127.0.0.1:22379,http://127.0.0.1:22381,http://127.0.0.1:22383");
    private static final String QUORUM_DIR = System.getProperty("etcd.quorum.dir", "");
    private static final String ETCD_EXE = System.getProperty("etcd.exe",
            "C:\\Users\\v_liyixili\\Desktop\\2026\\KafkaJAVA\\.session_tmps\\etcd\\etcd-v3.5.17-windows-amd64\\etcd.exe");
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private static final long LEASE_TTL = 3;

    private EtcdPartitionDrill() { }

    public static void main(String[] args) throws Exception {
        String[] nodes = ENDPOINTS.split(",");
        int healthy = countHealthy(nodes);
        int members = members(nodes).size();
        System.out.println("E14 nodes=" + nodes.length + " healthy=" + healthy + " members=" + members);

        String[] alive = nodes;
        long token3 = campaign(alive, "node-3of3");
        System.out.println("E14 campaignWith3of3=" + token3);
        resign(alive, "node-3of3");

        boolean killed1 = kill(1);
        Thread.sleep(3000);
        int healthyAfter1 = countHealthy(nodes);
        long token2 = campaign(alive, "node-2of3");
        System.out.println("E14 killedNode1=" + killed1 + " healthyAfter=" + healthyAfter1
                + " campaignWith2of3=" + token2);
        resign(alive, "node-2of3");

        boolean killed2 = kill(2);
        Thread.sleep(3000);
        int healthyAfter2 = countHealthy(nodes);
        long token1 = campaign(alive, "node-1of3");
        System.out.println("E14 killedNode2=" + killed2 + " healthyAfter=" + healthyAfter2
                + " campaignWith1of3=" + token1);

        restart(1);
        restart(2);
        boolean restored = waitHealthy(nodes, 3, 40_000);
        long tokenRestored = campaign(alive, "node-restored");
        System.out.println("E14 restored=" + restored + " campaignAfterRestore=" + tokenRestored);
        resign(alive, "node-restored");

        boolean ok = check("threeHealthyAndMembers", healthy == 3 && members == 3,
                "healthy=" + healthy + " members=" + members);
        ok &= check("campaignWithMajority", token3 > 0, "token=" + token3);
        ok &= check("majorityAfterOneDown", healthyAfter1 == 2 && token2 > 0,
                "healthy=" + healthyAfter1 + " token=" + token2);
        ok &= check("minorityCannotWrite", healthyAfter2 <= 1 && token1 == 0,
                "healthy=" + healthyAfter2 + " token=" + token1);
        ok &= check("quorumRestored", restored && tokenRestored > 0,
                "restored=" + restored + " token=" + tokenRestored);
        System.out.println("RESULT " + (ok ? "PASS" : "FAIL") + " E14");
        System.exit(ok ? 0 : 1);
    }

    // ---------- etcd HTTP ----------

    private static boolean healthy(String endpoint) {
        try {
            HttpResponse<String> resp = HTTP.send(HttpRequest.newBuilder(URI.create(endpoint + "/health"))
                    .timeout(Duration.ofSeconds(2)).GET().build(), HttpResponse.BodyHandlers.ofString());
            return resp.statusCode() == 200;
        } catch (Exception e) {
            return false;
        }
    }

    private static int countHealthy(String[] nodes) {
        int count = 0;
        for (String node : nodes) {
            if (healthy(node)) {
                count++;
            }
        }
        return count;
    }

    private static boolean waitHealthy(String[] nodes, int target, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (countHealthy(nodes) >= target) {
                return true;
            }
            Thread.sleep(500);
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> members(String[] nodes) {
        for (String endpoint : nodes) {
            try {
                // etcd v3 HTTP 网关的 member/list 只接受 POST
                String body = httpPost(endpoint + "/v3/cluster/member/list", "{}");
                List<Map<String, Object>> list = Json.arr(body, "members");
                if (!list.isEmpty()) {
                    return list;
                }
            } catch (Exception ignored) {
                // try next node
            }
        }
        return List.of();
    }

    /** 竞选 Leader：grant lease → txn compare create_revision==0 写 key → range 读 mod_revision。成功返回 token>0。 */
    private static long campaign(String[] endpoints, String nodeId) {
        for (String endpoint : endpoints) {
            long token = campaignOne(endpoint, nodeId);
            if (token > 0) {
                return token;
            }
        }
        return 0;
    }

    private static long campaignOne(String endpoint, String nodeId) {
        try {
            String grantResp = httpPost(endpoint + "/v3/lease/grant", "{\"TTL\":\"" + LEASE_TTL + "\"}");
            long lease = Json.longValue(grantResp, "ID", 0);
            if (lease <= 0) {
                return 0;
            }
            String key = b64("/e14/leader");
            String txn = "{\"compare\":[{\"result\":\"EQUAL\",\"target\":\"CREATE\",\"key\":\"" + key
                    + "\",\"create_revision\":\"0\"}],\"success\":[{\"request_put\":{\"key\":\"" + key
                    + "\",\"value\":\"" + b64(nodeId) + "\",\"lease\":\"" + lease + "\"}}],\"failure\":[]}";
            String txnResp = httpPost(endpoint + "/v3/kv/txn", txn);
            if (!txnResp.contains("\"succeeded\":true")) {
                return 0;
            }
            String rangeResp = httpPost(endpoint + "/v3/kv/range", "{\"key\":\"" + key + "\"}");
            return Json.longValue(rangeResp, "mod_revision", 0);
        } catch (Exception e) {
            return 0;
        }
    }

    private static void resign(String[] endpoints, String nodeId) {
        for (String endpoint : endpoints) {
            try {
                httpPost(endpoint + "/v3/kv/deleterange", "{\"key\":\"" + b64("/e14/leader") + "\"}");
                return;
            } catch (Exception ignored) {
                // try next node
            }
        }
    }

    private static String httpGet(String url) throws Exception {
        return HTTP.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(3)).GET().build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)).body();
    }

    private static String httpPost(String url, String body) throws Exception {
        return HTTP.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(4))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)).body();
    }

    private static String b64(String value) {
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    // ---------- 进程控制 ----------

    private static boolean kill(int node) throws Exception {
        long pid = Long.parseLong(Files.readString(Path.of(QUORUM_DIR, "node" + node, "etcd.pid")).trim());
        return ProcessHandle.of(pid).map(h -> {
            h.destroyForcibly();
            return true;
        }).orElse(false);
    }

    private static void restart(int node) throws Exception {
        Path nodeDir = Path.of(QUORUM_DIR, "node" + node);
        int clientPort = 22379 + (node - 1) * 2;
        int peerPort = 32379 + (node - 1) * 2;
        String initial = "node1=http://127.0.0.1:32379,node2=http://127.0.0.1:32381,node3=http://127.0.0.1:32383";
        Process p = new ProcessBuilder(ETCD_EXE,
                "--name", "node" + node,
                "--data-dir", nodeDir.resolve("data").toString(),
                "--listen-client-urls", "http://127.0.0.1:" + clientPort,
                "--advertise-client-urls", "http://127.0.0.1:" + clientPort,
                "--listen-peer-urls", "http://127.0.0.1:" + peerPort,
                "--initial-advertise-peer-urls", "http://127.0.0.1:" + peerPort,
                "--initial-cluster", initial,
                "--initial-cluster-token", "e14-quorum",
                "--initial-cluster-state", "new")
                .redirectOutput(nodeDir.resolve("etcd-restart.out").toFile())
                .redirectError(nodeDir.resolve("etcd-restart.err").toFile())
                .start();
        Files.writeString(nodeDir.resolve("etcd.pid"), String.valueOf(p.pid()));
        Thread.sleep(1500);
    }

    private static boolean check(String name, boolean condition, String detail) {
        System.out.println("ASSERT " + name + " " + (condition ? "OK" : "FAIL") + " " + detail);
        return condition;
    }

    /** 极简 JSON 文本提取（避免引入 Jackson 依赖）。 */
    private static final class Json {
        static long longValue(String json, String field, long fallback) {
            String key = "\"" + field + "\":";
            int idx = json.indexOf(key);
            if (idx < 0) {
                return fallback;
            }
            idx += key.length();
            while (idx < json.length() && (json.charAt(idx) == ' ' || json.charAt(idx) == '"')) {
                idx++;
            }
            int start = idx;
            while (idx < json.length() && (Character.isDigit(json.charAt(idx)) || json.charAt(idx) == '-')) {
                idx++;
            }
            try {
                return Long.parseLong(json.substring(start, idx));
            } catch (RuntimeException e) {
                return fallback;
            }
        }

        @SuppressWarnings("unchecked")
        static List<Map<String, Object>> arr(String json, String field) {
            // 仅用于判定 members 数量：统计 "ID":"..." 出现次数
            String key = "\"members\":[";
            int start = json.indexOf(key);
            if (start < 0) {
                return List.of();
            }
            int depth = 0;
            int count = 0;
            for (int i = start + key.length() - 1; i < json.length(); i++) {
                char c = json.charAt(i);
                if (c == '[' && depth == 0 && i > start + key.length() - 1) {
                    break;
                }
                if (c == '{') {
                    if (depth == 0) {
                        count++;
                    }
                    depth++;
                } else if (c == '}') {
                    depth--;
                } else if (c == ']' && depth == 0 && i > start + key.length() - 1) {
                    break;
                }
            }
            java.util.ArrayList<Map<String, Object>> out = new java.util.ArrayList<>();
            for (int i = 0; i < count; i++) {
                out.add(Map.of("index", i));
            }
            return out;
        }
    }
}