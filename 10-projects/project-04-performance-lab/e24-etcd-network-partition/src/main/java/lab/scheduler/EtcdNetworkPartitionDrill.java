package lab.scheduler;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;

/**
 * E24：调度真实网络分区演练（WSL2 Ubuntu + iptables + 3 节点 etcd v3.5.17 集群）。
 *
 * 与 E14 的区别：E14 用「kill 进程」模拟节点不可用；本实验用 iptables 真正阻断网络
 * （对 node1 的 client/peer 端口加 DROP 规则）模拟**网络分区**，节点进程仍活着。
 *
 * 验证：
 * 1. 3 节点健康、members=3；
 * 2. 通过 node1 竞选 Leader（租约 TTL=3s）→ tokenA > 0；
 * 3. iptables 阻断 node1 的 client(22379) 与 peer(32379) 端口 → node1 不可达（健康检查失败），node2/node3 仍健康；
 * 4. 被隔离的 node1 无法竞选（通过 node1 的请求失败 → token=0）；
 * 5. 租约到期（分区后无法续约）→ 多数派（node2）重新竞选成功 → tokenB > tokenA（新任期）；
 * 6. 再阻断 node2 → 只剩 node3（1/3，少数派）→ 竞选失败（无法写）；
 * 7. 解除 iptables → 恢复 3/3 → 多数派再次竞选成功。
 *
 * 仅用 JDK HttpClient（etcd v3 HTTP 网关）与 ProcessBuilder 调用 iptables；
 * 以 WSL 内 root 运行（由 tools/verify-e24-etcd-network-partition.ps1 调用）。
 * 不伪造结果：任何断言失败即非零退出。
 */
public final class EtcdNetworkPartitionDrill {
    private static final String[] NODES = System.getProperty("e24.endpoints",
            "http://127.0.0.1:22379,http://127.0.0.1:22381,http://127.0.0.1:22383").split(",");
    private static final int[] CLIENT_PORTS = {22379, 22381, 22383};
    private static final int[] PEER_PORTS = {32379, 32381, 32383};
    private static final long LEASE_TTL = 3;

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    private EtcdNetworkPartitionDrill() { }

    public static void main(String[] args) throws Exception {
        iptablesCleanup();
        boolean ok = true;
        int healthy = countHealthy();
        int members = memberCount();
        System.out.println("E24 nodes=" + NODES.length + " healthy=" + healthy + " members=" + members);
        ok &= check("threeHealthyAndMembers", healthy == 3 && members == 3,
                "healthy=" + healthy + " members=" + members);

        deleteLeaderKey(NODES[0]);
        long tokenA = campaign(NODES[0]);
        ok &= check("campaignOnNode1", tokenA > 0, "tokenA=" + tokenA);

        // 关键：用 iptables 阻断 node1 的网络（进程仍在运行，但网络不可达 = 真实网络分区）
        blockNode(1);
        System.out.println("E24 partition node1 (iptables DROP)");
        Thread.sleep(1500);
        boolean node1Unreachable = !healthy(NODES[0]);
        int healthyAfter1 = countHealthy();
        ok &= check("node1UnreachableByNetwork", node1Unreachable && healthyAfter1 == 2,
                "node1Healthy=" + !node1Unreachable + " healthyAfter=" + healthyAfter1);

        // 被隔离的 node1 上不能竞选/写入
        long tokenIsolated = campaign(NODES[0]);
        ok &= check("isolatedNodeCannotCampaign", tokenIsolated == 0, "tokenIsolated=" + tokenIsolated);

        // 租约到期：分区后 node1 无法续约，租约 3s 过期，多数派 node2 可以重新竞选
        Thread.sleep(3500);
        long tokenB = campaign(NODES[1]);
        ok &= check("majorityReelectsAfterLeaseExpiry", tokenB > 0 && tokenB > tokenA,
                "tokenA=" + tokenA + " tokenB=" + tokenB);
        deleteLeaderKey(NODES[1]); // resign，便于后续轮次重新竞选

        // 再隔离 node2：剩 node3（1/3 少数派）不能写
        // 注意：无 quorum 时 etcd 的 /health 对节点自身也返回不健康（不只是被隔离的节点）
        blockNode(2);
        Thread.sleep(1500);
        int healthyAfter2 = countHealthy();
        long tokenMinority = campaign(NODES[2]);
        ok &= check("minorityNodeCannotCampaign", healthyAfter2 <= 1 && tokenMinority == 0,
                "healthyAfter=" + healthyAfter2 + " tokenMinority=" + tokenMinority);

        // 解除 iptables：quorum 恢复
        iptablesCleanup();
        boolean restored = waitHealthy(3, 20_000);
        deleteLeaderKey(NODES[1]); // 清理残留任期 key
        long tokenRestored = campaign(NODES[1]);
        ok &= check("quorumRestored", restored && tokenRestored > 0,
                "restored=" + restored + " tokenRestored=" + tokenRestored);

        System.out.println("RESULT " + (ok ? "PASS" : "FAIL") + " E24");
        System.exit(ok ? 0 : 1);
    }

    // ---------- iptables（模拟网络分区） ----------

    private static void blockNode(int oneBased) throws Exception {
        int clientPort = CLIENT_PORTS[oneBased - 1];
        int peerPort = PEER_PORTS[oneBased - 1];
        // 进/出两个方向都阻断该节点的 client 与 peer 端口
        run("iptables", "-I", "INPUT", "-p", "tcp", "--dport", String.valueOf(clientPort), "-j", "DROP");
        run("iptables", "-I", "INPUT", "-p", "tcp", "--dport", String.valueOf(peerPort), "-j", "DROP");
        run("iptables", "-I", "INPUT", "-p", "tcp", "--sport", String.valueOf(clientPort), "-j", "DROP");
        run("iptables", "-I", "INPUT", "-p", "tcp", "--sport", String.valueOf(peerPort), "-j", "DROP");
    }

    private static void iptablesCleanup() throws Exception {
        for (int i = 0; i < CLIENT_PORTS.length; i++) {
            for (String port : new String[]{String.valueOf(CLIENT_PORTS[i]), String.valueOf(PEER_PORTS[i])}) {
                for (String dir : new String[]{"--dport", "--sport"}) {
                    // 重复删到没有为止（忽略错误）
                    for (int n = 0; n < 3; n++) {
                        try {
                            run("iptables", "-D", "INPUT", "-p", "tcp", dir, port, "-j", "DROP");
                        } catch (RuntimeException e) {
                            break;
                        }
                    }
                }
            }
        }
    }

    private static void run(String... command) throws Exception {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int code = process.waitFor();
        if (code != 0) {
            throw new IllegalStateException("command failed (" + code + "): " + String.join(" ", command) + " " + out);
        }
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

    private static int countHealthy() {
        int count = 0;
        for (String node : NODES) {
            if (healthy(node)) {
                count++;
            }
        }
        return count;
    }

    private static boolean waitHealthy(int target, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (countHealthy() >= target) {
                return true;
            }
            Thread.sleep(500);
        }
        return false;
    }

    private static int memberCount() {
        for (String node : NODES) {
            try {
                String body = post(node + "/v3/cluster/member/list", "{}");
                int count = countMembers(body);
                if (count > 0) {
                    return count;
                }
            } catch (Exception ignored) {
                // try next node
            }
        }
        return 0;
    }

    /** 竞选 Leader：grant lease → txn compare create_revision==0 写 key → range 读 mod_revision。 */
    private static long campaign(String endpoint) {
        try {
            String grantResp = post(endpoint + "/v3/lease/grant", "{\"TTL\":\"" + LEASE_TTL + "\"}");
            long lease = longValue(grantResp, "ID", 0);
            if (lease <= 0) {
                return 0;
            }
            String key = b64("/e24/leader");
            String txn = "{\"compare\":[{\"result\":\"EQUAL\",\"target\":\"CREATE\",\"key\":\"" + key
                    + "\",\"create_revision\":\"0\"}],\"success\":[{\"request_put\":{\"key\":\"" + key
                    + "\",\"value\":\"" + b64("candidate") + "\",\"lease\":\"" + lease + "\"}}],\"failure\":[]}";
            String txnResp = post(endpoint + "/v3/kv/txn", txn);
            if (!txnResp.contains("\"succeeded\":true")) {
                return 0;
            }
            String rangeResp = post(endpoint + "/v3/kv/range", "{\"key\":\"" + key + "\"}");
            return longValue(rangeResp, "mod_revision", 0);
        } catch (Exception e) {
            return 0;
        }
    }

    private static void deleteLeaderKey(String endpoint) {
        try {
            post(endpoint + "/v3/kv/deleterange", "{\"key\":\"" + b64("/e24/leader") + "\"}");
        } catch (Exception ignored) {
            // best-effort
        }
    }

    private static String post(String url, String body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(4))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build();
        HttpResponse<String> resp = HTTP.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() >= 400) {
            throw new IllegalStateException("http " + resp.statusCode());
        }
        return resp.body();
    }

    private static String b64(String value) {
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private static long longValue(String json, String field, long fallback) {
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

    /** 统计 members 数组里的成员数（按顶层对象计数）。 */
    private static int countMembers(String json) {
        String key = "\"members\":[";
        int start = json.indexOf(key);
        if (start < 0) {
            return 0;
        }
        int depth = 0;
        int count = 0;
        for (int i = start + key.length() - 1; i < json.length(); i++) {
            char c = json.charAt(i);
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
        return count;
    }

    private static boolean check(String name, boolean condition, String detail) {
        System.out.println("ASSERT " + name + " " + (condition ? "OK" : "FAIL") + " " + detail);
        return condition;
    }
}
