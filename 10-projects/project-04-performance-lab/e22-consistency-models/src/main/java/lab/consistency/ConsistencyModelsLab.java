package lab.consistency;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.util.Base64;

/**
 * E22：分布式一致性模型验证（读己之写 / 单调读 / 线性一致）。
 *
 * 用 MySQL 三个库模拟「主库 + 两个异步副本」：副本通过显式版本水位（replication lag）控制
 * 已经应用到哪个版本，从而确定性复现复制延迟，不依赖时间竞态。
 *
 * 验证：
 * 1. <b>异步副本可读到旧值</b>：主库写 v1，副本水位未到 → 读到 null（非强一致）。
 * 2. <b>读己之写被违反</b>：客户端写 v2 后立即读副本 → 读到 v1；改读主库 → 读到 v2（修复）。
 * 3. <b>单调读被违反</b>：客户端先在副本1看到 v2，再从落后副本2读到 v1；
 *    粘性路由到副本1 → 一直读到 v2（修复）。
 * 4. <b>线性一致读（etcd/Raft）</b>：写入后立即读同一 etcd 节点必见新值（默认线性一致读）。
 *
 * 依赖外部脚本 tools/verify-e22-consistency-models.ps1（MySQL 13306 + etcd 2379）。
 */
public final class ConsistencyModelsLab {
    private static final String HOST = System.getProperty("e22.db.host", "127.0.0.1");
    private static final String PORT = System.getProperty("e22.db.port", "13306");
    private static final String USER = System.getProperty("e22.db.user", "root");
    private static final String PASSWORD = System.getProperty("e22.db.password", "");
    private static final String ETCD = System.getProperty("e22.etcd", "http://127.0.0.1:2379");
    private static final String ROOT_URL = "jdbc:mysql://" + HOST + ":" + PORT
            + "/?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC";
    private static final String PRIMARY = dbUrl("e22_primary");
    private static final String REPLICA_FAST = dbUrl("e22_replica1");
    private static final String REPLICA_SLOW = dbUrl("e22_replica2");

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private static final ObjectMapper JSON = new ObjectMapper();

    private ConsistencyModelsLab() { }

    private static String dbUrl(String db) {
        return "jdbc:mysql://" + HOST + ":" + PORT + "/" + db
                + "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC";
    }

    public static void main(String[] args) throws Exception {
        ensureDatabases();
        boolean ok = true;
        ok &= check("asyncReplicaReadsStale", runAsyncReplicaStale());
        ok &= check("readYourWritesViolatedOnReplica", runReadYourWrites());
        ok &= check("monotonicReadsViolatedAcrossReplicas", runMonotonicReads());
        ok &= check("etcdLinearizableReadSeesLatestWrite", runEtcdLinearizable());
        System.out.println("RESULT " + (ok ? "PASS" : "FAIL") + " E22");
        System.exit(ok ? 0 : 1);
    }

    /** 1. 异步副本：主库写 v1 后，水位未同步的副本读到 null（非强一致）。 */
    private static boolean runAsyncReplicaStale() throws Exception {
        reset();
        writePrimary("k", "v1", 1);
        applyToReplica(REPLICA_FAST, 0); // 水位 0：未同步
        applyToReplica(REPLICA_SLOW, 0);
        String fromReplica = read(REPLICA_SLOW, "k");
        String fromPrimary = read(PRIMARY, "k");
        boolean ok = fromReplica == null && "v1".equals(fromPrimary);
        return report("asyncReplicaStale", ok, "replica=" + fromReplica + " primary=" + fromPrimary);
    }

    /** 2. 读己之写：客户端写 v2 后立刻读副本（水位 1）→ 旧值 v1；读主库 → v2。 */
    private static boolean runReadYourWrites() throws Exception {
        reset();
        writePrimary("k", "v1", 1);
        applyToReplica(REPLICA_FAST, 1);
        applyToReplica(REPLICA_SLOW, 1);
        // 客户端写 v2 到主库（副本水位仍是 1）
        writePrimary("k", "v2", 2);
        String replicaRead = read(REPLICA_SLOW, "k");   // 违反读己之写
        String primaryRead = read(PRIMARY, "k");        // 路由到主库 → 修复
        boolean ok = "v1".equals(replicaRead) && "v2".equals(primaryRead);
        return report("readYourWrites", ok, "replicaRead=" + replicaRead + " primaryRead=" + primaryRead);
    }

    /** 3. 单调读：客户端已在副本1看到 v2，再从落后副本2读到 v1（违反）；粘性到副本1 → v2。 */
    private static boolean runMonotonicReads() throws Exception {
        reset();
        writePrimary("k", "v1", 1);
        applyToReplica(REPLICA_FAST, 1);
        applyToReplica(REPLICA_SLOW, 1);
        writePrimary("k", "v2", 2);
        applyToReplica(REPLICA_FAST, 2);   // 副本1 已同步到 v2
        applyToReplica(REPLICA_SLOW, 1);   // 副本2 仍停在 v1
        String firstRead = read(REPLICA_FAST, "k");    // 看到 v2
        String laggingRead = read(REPLICA_SLOW, "k");  // 再读副本2 → 回到 v1（违反单调读）
        String stickyRead = read(REPLICA_FAST, "k");   // 粘性路由 → 仍是 v2
        boolean ok = "v2".equals(firstRead) && "v1".equals(laggingRead) && "v2".equals(stickyRead);
        return report("monotonicReads", ok, "first=" + firstRead + " lagging=" + laggingRead
                + " sticky=" + stickyRead);
    }

    /** 4. etcd（Raft）线性一致读：写入后立即读必见新值。 */
    private static boolean runEtcdLinearizable() throws Exception {
        String key = b64("/e22/linearizable");
        String value = "v-" + System.nanoTime();
        post("/v3/kv/put", "{\"key\":\"" + key + "\",\"value\":\"" + b64(value) + "\"}");
        String read = getValue(key);
        boolean ok = value.equals(read);
        return report("etcdLinearizable", ok, "written=" + value + " read=" + read);
    }

    // ---------- 模拟复制 ----------

    /**
     * 把主库 t_kv 中 ver &lt;= maxVer 的行应用到指定副本（模拟「副本已同步到哪个版本」）。
     */
    private static void applyToReplica(String replicaUrl, int maxVer) throws Exception {
        try (Connection primary = DriverManager.getConnection(PRIMARY, USER, PASSWORD);
             Connection replica = DriverManager.getConnection(replicaUrl, USER, PASSWORD)) {
            String sql = "SELECT k, v, ver FROM t_kv WHERE ver <= ?";
            try (PreparedStatement ps = primary.prepareStatement(sql)) {
                ps.setInt(1, maxVer);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        try (PreparedStatement upsert = replica.prepareStatement(
                                "INSERT INTO t_kv(k, v, ver) VALUES (?,?,?) " +
                                        "ON DUPLICATE KEY UPDATE v = IF(VALUES(ver) >= ver, VALUES(v), v), " +
                                        "ver = IF(VALUES(ver) >= ver, VALUES(ver), ver)")) {
                            upsert.setString(1, rs.getString("k"));
                            upsert.setString(2, rs.getString("v"));
                            upsert.setInt(3, rs.getInt("ver"));
                            upsert.executeUpdate();
                        }
                    }
                }
            }
        }
    }

    private static void writePrimary(String key, String value, int ver) throws Exception {
        try (Connection c = DriverManager.getConnection(PRIMARY, USER, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO t_kv(k, v, ver) VALUES (?,?,?) " +
                             "ON DUPLICATE KEY UPDATE v = VALUES(v), ver = VALUES(ver)")) {
            ps.setString(1, key);
            ps.setString(2, value);
            ps.setInt(3, ver);
            ps.executeUpdate();
        }
    }

    private static String read(String url, String key) throws Exception {
        try (Connection c = DriverManager.getConnection(url, USER, PASSWORD);
             PreparedStatement ps = c.prepareStatement("SELECT v FROM t_kv WHERE k = ?")) {
            ps.setString(1, key);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    private static void ensureDatabases() throws Exception {
        try (Connection connection = DriverManager.getConnection(ROOT_URL, USER, PASSWORD);
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE IF NOT EXISTS e22_primary");
            statement.execute("CREATE DATABASE IF NOT EXISTS e22_replica1");
            statement.execute("CREATE DATABASE IF NOT EXISTS e22_replica2");
        }
        for (String url : new String[]{PRIMARY, REPLICA_FAST, REPLICA_SLOW}) {
            try (Connection c = DriverManager.getConnection(url, USER, PASSWORD);
                 Statement s = c.createStatement()) {
                s.execute("CREATE TABLE IF NOT EXISTS t_kv (k VARCHAR(32) PRIMARY KEY, v VARCHAR(64) NOT NULL, " +
                        "ver INT NOT NULL)");
            }
        }
    }

    private static void reset() throws Exception {
        for (String url : new String[]{PRIMARY, REPLICA_FAST, REPLICA_SLOW}) {
            try (Connection c = DriverManager.getConnection(url, USER, PASSWORD);
                 Statement s = c.createStatement()) {
                s.execute("DELETE FROM t_kv");
            }
        }
    }

    // ---------- etcd HTTP ----------

    private static void post(String path, String body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(ETCD + path))
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(5))
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() >= 400) {
            throw new IllegalStateException("etcd http " + response.statusCode());
        }
    }

    private static String getValue(String b64Key) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(ETCD + "/v3/kv/range"))
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(5))
                .POST(HttpRequest.BodyPublishers.ofString("{\"key\":\"" + b64Key + "\"}", StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        JsonNode root = JSON.readTree(response.body());
        JsonNode kvs = root.path("kvs");
        if (kvs.isArray() && kvs.size() > 0) {
            return new String(Base64.getDecoder().decode(kvs.get(0).path("value").asText("")), StandardCharsets.UTF_8);
        }
        return null;
    }

    private static String b64(String value) {
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private static boolean report(String name, boolean condition, String detail) {
        System.out.println("ASSERT " + name + " " + (condition ? "OK" : "FAIL") + " " + detail);
        return condition;
    }

    private static boolean check(String name, boolean condition) {
        return condition;
    }
}
