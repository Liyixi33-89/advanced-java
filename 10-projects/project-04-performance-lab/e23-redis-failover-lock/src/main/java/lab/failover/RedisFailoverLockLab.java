package lab.failover;

import redis.clients.jedis.Jedis;
import redis.clients.jedis.params.SetParams;

/**
 * E23：Redis 主从切换丢锁（E20 未覆盖的真实缺陷）。
 *
 * 复现「异步复制丢写」导致的分布式锁双持：
 * 1. 主(6390) + 从(6391) 建立复制；
 * 2. 锁写入主节点（A 持有），此时复制尚未到达从节点（模拟复制链路中断/主宕机前未同步）；
 * 3. 从节点提升为新主（SLAVEOF NO ONE）→ 新主上没有这把锁；
 * 4. B 在新主上 SET NX PX 成功 → **A 与 B 同时「持有」同一把锁**（双持/丢锁）；
 * 5. 没有 fencing 时 A、B 都写入受保护资源 → 数据被覆盖；
 * 6. 有 fencing token（资源侧单调版本）时，旧持有者 A 的写入被拒。
 *
 * 依赖外部脚本 tools/verify-e23-redis-failover-lock.ps1（自启主从 6390/6391）。
 */
public final class RedisFailoverLockLab {
    private static final String HOST = System.getProperty("e23.redis.host", "127.0.0.1");
    private static final int MASTER_PORT = Integer.parseInt(System.getProperty("e23.master.port", "6390"));
    private static final int REPLICA_PORT = Integer.parseInt(System.getProperty("e23.replica.port", "6391"));
    private static final String LOCK_KEY = "e23:lock:order-1";
    private static final String RESOURCE_KEY = "e23:resource:order-1";
    private static final String FENCE_KEY = "e23:fence:order-1";

    private RedisFailoverLockLab() { }

    public static void main(String[] args) throws Exception {
        boolean ok = true;
        try (Jedis master = new Jedis(HOST, MASTER_PORT); Jedis replica = new Jedis(HOST, REPLICA_PORT)) {
            // 从节点是只读的：只清理主节点（清理命令会复制到从）
            master.del(LOCK_KEY, RESOURCE_KEY, FENCE_KEY);
            ok &= check("replicationUp", waitReplicationUp(master, replica));
            ok &= check("lockReplicatedNormally", runLockReplicated(master, replica));
            ok &= check("lostLockOnFailover", runLostLockOnFailover(master, replica));
            ok &= check("dualHolderWritesBothSucceed", runDualWrite(master, replica));
            ok &= check("fencingRejectsStaleHolder", runFencing(master, replica));
        }
        System.out.println("RESULT " + (ok ? "PASS" : "FAIL") + " E23");
        System.exit(ok ? 0 : 1);
    }

    /** 等待复制建立：主 has connected_slaves>=1，从 master_link_status:up。 */
    private static boolean waitReplicationUp(Jedis master, Jedis replica) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 15_000;
        while (System.currentTimeMillis() < deadline) {
            String masterInfo = master.info("replication");
            String replicaInfo = replica.info("replication");
            boolean masterOk = masterInfo != null && masterInfo.contains("connected_slaves:1");
            boolean replicaOk = replicaInfo != null && replicaInfo.contains("master_link_status:up");
            if (masterOk && replicaOk) {
                return report("replicationUp", true, "master=connected_slaves:1 replica=link:up");
            }
            Thread.sleep(200);
        }
        return report("replicationUp", false, "replication not established in 15s");
    }

    /** 正常情况：锁写入主后会复制到从（证明复制链路本来是通的）。 */
    private static boolean runLockReplicated(Jedis master, Jedis replica) throws Exception {
        master.del(LOCK_KEY);
        String set = master.set(LOCK_KEY, "owner-warmup", SetParams.setParams().nx().px(2000));
        // 等复制（从节点异步接收）
        long deadline = System.currentTimeMillis() + 3000;
        String onReplica = null;
        while (System.currentTimeMillis() < deadline) {
            onReplica = replica.get(LOCK_KEY);
            if ("owner-warmup".equals(onReplica)) {
                break;
            }
            Thread.sleep(50);
        }
        master.del(LOCK_KEY);
        Thread.sleep(200); // 等 del 也复制过去
        boolean ok = "OK".equals(set) && "owner-warmup".equals(onReplica);
        return report("lockReplicated", ok, "replicaValue=" + onReplica);
    }

    /**
     * 核心场景：从节点在锁写入前断开复制 → 主上写锁 → 从提升为新主 → 新主没有锁。
     * （等价于「主宕机时这把锁还没复制到从」）
     */
    private static boolean runLostLockOnFailover(Jedis master, Jedis replica) throws Exception {
        // 1. 断开复制并提升为新主（模拟主宕机后从被提升；此时从可写）
        replica.slaveofNoOne();
        Thread.sleep(300);
        replica.del(LOCK_KEY, RESOURCE_KEY, FENCE_KEY); // 新主清掉之前复制的测试残留
        master.del(RESOURCE_KEY, FENCE_KEY + ":seen");

        // 2. A 在旧主节点拿锁（此时主从已断开复制）
        String aSet = master.set(LOCK_KEY, "owner-A", SetParams.setParams().nx().px(30_000));
        boolean aHolds = "OK".equals(aSet);

        // 3. 从节点已提升为新主：它上面没有这把锁
        String onNewMaster = replica.get(LOCK_KEY);
        boolean lockMissingOnNewMaster = onNewMaster == null;

        // 4. B 在新主上拿同一把锁 → 成功（A、B 双持）
        String bSet = replica.set(LOCK_KEY, "owner-B", SetParams.setParams().nx().px(30_000));
        boolean bHolds = "OK".equals(bSet);
        String newMasterOwner = replica.get(LOCK_KEY);

        boolean ok = aHolds && lockMissingOnNewMaster && bHolds && "owner-B".equals(newMasterOwner);
        return report("lostLockOnFailover", ok, "aHolds=" + aHolds + " newMasterHadLock=" + onNewMaster
                + " bHolds=" + bHolds + " newMasterOwner=" + newMasterOwner);
    }

    /** 双持后果：没有 fencing 时，A（旧持有者）与 B（新持有者）都写入受保护资源 → 后写覆盖前写。 */
    private static boolean runDualWrite(Jedis master, Jedis replica) {
        replica.set(RESOURCE_KEY, "value-B");
        master.set(RESOURCE_KEY, "value-A-stale"); // A 仍认为自己持有锁，直接写
        // 资源在新主上：B 先写，A 的旧写覆盖
        replica.set(RESOURCE_KEY, "value-B");
        String afterB = replica.get(RESOURCE_KEY);
        // A 的旧持有者写入（模拟它继续对资源写）
        replica.set(RESOURCE_KEY, "value-A-stale");
        String afterStaleA = replica.get(RESOURCE_KEY);
        boolean ok = "value-B".equals(afterB) && "value-A-stale".equals(afterStaleA);
        return report("dualWrite", ok, "afterB=" + afterB + " afterStaleA=" + afterStaleA);
    }

    /** 修复：资源侧 fencing token（单调递增）拒绝旧持有者的写入。 */
    private static boolean runFencing(Jedis master, Jedis replica) {
        // 资源侧记录已见最大 token；新主任期内取号从当前值继续（这里显式模拟「新主从 1 开始」）
        replica.del(FENCE_KEY + ":seen", RESOURCE_KEY);
        long tokenA = 1;   // A 在旧主的 token
        long tokenB = 2;   // B 在新主的 token（单调递增：新主必须保证不重复发号）
        boolean writeB = fenceWrite(replica, tokenB, "value-B");
        boolean writeA = fenceWrite(replica, tokenA, "value-A-stale");
        String value = replica.get(RESOURCE_KEY);
        boolean ok = writeB && !writeA && "value-B".equals(value);
        return report("fencing", ok, "writeA=" + writeA + " writeB=" + writeB + " value=" + value);
    }

    private static boolean fenceWrite(Jedis jedis, long token, String value) {
        String lua = "local seen = tonumber(redis.call('get', KEYS[1]) or '0') " +
                "if tonumber(ARGV[1]) >= seen then " +
                "  redis.call('set', KEYS[1], ARGV[1]) " +
                "  redis.call('set', KEYS[2], ARGV[2]) " +
                "  return 1 " +
                "end return 0";
        Object result = jedis.eval(lua,
                java.util.List.of(FENCE_KEY + ":seen", RESOURCE_KEY),
                java.util.List.of(String.valueOf(token), value));
        return Long.valueOf(1L).equals(result);
    }

    private static boolean report(String name, boolean condition, String detail) {
        System.out.println("ASSERT " + name + " " + (condition ? "OK" : "FAIL") + " " + detail);
        return condition;
    }

    private static boolean check(String name, boolean condition) {
        return condition;
    }
}
