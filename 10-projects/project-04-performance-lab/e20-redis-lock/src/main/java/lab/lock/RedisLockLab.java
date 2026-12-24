package lab.lock;

import redis.clients.jedis.Jedis;
import redis.clients.jedis.params.SetParams;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * E20：Redis 分布式锁的正确性边界（真实 Redis 6379，Jedis 3.8.0）。
 *
 * 验证：
 * 1. SET NX PX 加锁互斥：两个客户端并发抢锁只有一个成功；
 * 2. 解锁必须校验 value（Lua）：持有者 A 的锁过期、B 重新拿到锁后，A 延迟解锁不能删掉 B 的锁；
 * 3. 锁过期后旧持有者仍在执行：用 fencing token（单调递增版本号）在「受保护资源」侧拒绝旧持有者写入；
 * 4. 锁续期：持有者定期续期可延长持有时间；不续期则过期；
 * 5. 无 fencing 时旧持有者写入会成功（对照组，证明「锁 ≠ 安全」）。
 *
 * 依赖外部脚本 tools/verify-e20-redis-lock.ps1（Redis 6379）。
 */
public final class RedisLockLab {
    private static final String HOST = System.getProperty("e20.redis.host", "127.0.0.1");
    private static final int PORT = Integer.parseInt(System.getProperty("e20.redis.port", "6379"));
    private static final String LOCK_KEY = "e20:lock:order-1";
    private static final String FENCE_KEY = "e20:fence:order-1";
    private static final String RESOURCE_KEY = "e20:resource:order-1";

    /** 解锁必须比对 value：只有锁的持有者才能删锁。 */
    private static final String UNLOCK_LUA =
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end";

    private RedisLockLab() { }

    public static void main(String[] args) throws Exception {
        try (Jedis setup = new Jedis(HOST, PORT)) {
            setup.del(LOCK_KEY, FENCE_KEY, RESOURCE_KEY);
        }
        boolean ok = true;
        ok &= check("mutexSetNxPx", runMutex());
        ok &= check("unlockChecksOwnerValue", runUnlockOwnerCheck());
        ok &= check("fencingRejectsStaleHolder", runFencing());
        ok &= check("withoutFencingStaleWriteSucceeds", runNoFencingControl());
        ok &= check("renewExtendsLease", runRenew());
        System.out.println("RESULT " + (ok ? "PASS" : "FAIL") + " E20");
        System.exit(ok ? 0 : 1);
    }

    /** 1. 两客户端并发 SET NX PX：仅一个成功。 */
    private static boolean runMutex() throws Exception {
        try (Jedis setup = new Jedis(HOST, PORT)) {
            setup.del(LOCK_KEY);
        }
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger winners = new AtomicInteger();
        Thread t1 = new Thread(() -> tryLock(start, "owner-A", winners));
        Thread t2 = new Thread(() -> tryLock(start, "owner-B", winners));
        t1.start();
        t2.start();
        start.countDown();
        t1.join(5_000);
        t2.join(5_000);
        String owner;
        try (Jedis jedis = new Jedis(HOST, PORT)) {
            owner = jedis.get(LOCK_KEY);
        }
        boolean ok = winners.get() == 1 && (owner.equals("owner-A") || owner.equals("owner-B"));
        return report("mutex", ok, "winners=" + winners.get() + " owner=" + owner);
    }

    private static void tryLock(CountDownLatch start, String owner, AtomicInteger winners) {
        try (Jedis jedis = new Jedis(HOST, PORT)) {
            start.await(3, TimeUnit.SECONDS);
            String result = jedis.set(LOCK_KEY, owner, SetParams.setParams().nx().px(10_000));
            if ("OK".equals(result)) {
                winners.incrementAndGet();
            }
        } catch (Exception ignored) {
            // 连接失败计入失败方
        }
    }

    /** 2. 锁过期后 A 的延迟解锁不能删掉 B 的锁（value 校验）。 */
    private static boolean runUnlockOwnerCheck() throws Exception {
        try (Jedis jedis = new Jedis(HOST, PORT)) {
            jedis.del(LOCK_KEY);
            // A 加锁（短 TTL）后「卡住」；锁过期后 B 拿到锁
            String lockA = jedis.set(LOCK_KEY, "owner-A", SetParams.setParams().nx().px(120));
            boolean aGot = "OK".equals(lockA);
            Thread.sleep(200);
            String lockB = jedis.set(LOCK_KEY, "owner-B", SetParams.setParams().nx().px(10_000));
            boolean bGot = "OK".equals(lockB);
            // A 恢复后直接 DEL 会误删 B 的锁；用 Lua 校验 value 则拒绝
            Long deleted = (Long) jedis.eval(UNLOCK_LUA, java.util.List.of(LOCK_KEY), java.util.List.of("owner-A"));
            String currentOwner = jedis.get(LOCK_KEY);
            boolean ok = aGot && bGot && deleted != null && deleted == 0L && "owner-B".equals(currentOwner);
            return report("unlockValueCheck", ok,
                    "aGot=" + aGot + " bGot=" + bGot + " deleted=" + deleted + " owner=" + currentOwner);
        }
    }

    /**
     * 3. 锁过期后旧持有者仍在执行：受保护资源侧用 fencing token 拒绝旧写入。
     *    A 拿锁（token=1）→ 锁过期 → B 拿锁（token=2）→ A 写入被拒（它的 token 小于最新）。
     */
    private static boolean runFencing() throws Exception {
        try (Jedis jedis = new Jedis(HOST, PORT)) {
            jedis.del(LOCK_KEY, FENCE_KEY, RESOURCE_KEY);
            // A 拿锁并取 token
            boolean aGot = "OK".equals(jedis.set(LOCK_KEY, "owner-A", SetParams.setParams().nx().px(120)));
            long tokenA = jedis.incr(FENCE_KEY);
            Thread.sleep(200); // A 的锁过期（A 因 GC/慢查询卡住）
            boolean bGot = "OK".equals(jedis.set(LOCK_KEY, "owner-B", SetParams.setParams().nx().px(10_000)));
            long tokenB = jedis.incr(FENCE_KEY);
            // 资源侧只接受 >= 已见最大 token 的写入
            boolean writeB = writeWithFence(jedis, tokenB, "value-B");
            boolean writeA = writeWithFence(jedis, tokenA, "value-A-stale");
            String value = jedis.get(RESOURCE_KEY);
            boolean ok = aGot && bGot && tokenA == 1 && tokenB == 2 && writeB && !writeA
                    && "value-B".equals(value);
            return report("fencing", ok, "tokenA=" + tokenA + " tokenB=" + tokenB
                    + " writeA=" + writeA + " writeB=" + writeB + " value=" + value);
        }
    }

    /** 资源侧 fencing 校验：记录已见最大 token，拒绝更小 token 的写入。 */
    private static boolean writeWithFence(Jedis jedis, long token, String value) {
        String lua = "local seen = tonumber(redis.call('get', KEYS[1]) or '0') " +
                "if tonumber(ARGV[1]) >= seen then " +
                "  redis.call('set', KEYS[1], ARGV[1]) " +
                "  redis.call('set', KEYS[2], ARGV[2]) " +
                "  return 1 " +
                "end return 0";
        Object result = jedis.eval(lua, java.util.List.of(FENCE_KEY + ":seen", RESOURCE_KEY),
                java.util.List.of(String.valueOf(token), value));
        return Long.valueOf(1L).equals(result);
    }

    /** 4. 对照组：没有 fencing 时，锁过期的旧持有者写入仍然成功（证明锁 ≠ 安全）。 */
    private static boolean runNoFencingControl() throws Exception {
        try (Jedis jedis = new Jedis(HOST, PORT)) {
            jedis.del(LOCK_KEY, RESOURCE_KEY);
            boolean aGot = "OK".equals(jedis.set(LOCK_KEY, "owner-A", SetParams.setParams().nx().px(120)));
            Thread.sleep(200);
            boolean bGot = "OK".equals(jedis.set(LOCK_KEY, "owner-B", SetParams.setParams().nx().px(10_000)));
            // B 已写，A（旧持有者，锁已过期）仍直接写 → 覆盖 B
            jedis.set(RESOURCE_KEY, "value-B");
            jedis.set(RESOURCE_KEY, "value-A-stale");
            boolean ok = aGot && bGot && "value-A-stale".equals(jedis.get(RESOURCE_KEY));
            return report("noFencing", ok, "value=" + jedis.get(RESOURCE_KEY));
        }
    }

    /** 5. 续期：PX 过期前续期延长持有；不续期则过期可被他人获取。 */
    private static boolean runRenew() throws Exception {
        try (Jedis jedis = new Jedis(HOST, PORT)) {
            jedis.del(LOCK_KEY);
            boolean got = "OK".equals(jedis.set(LOCK_KEY, "owner-A", SetParams.setParams().nx().px(400)));
            Thread.sleep(250);
            Long renewed = (Long) jedis.eval(
                    "if redis.call('get', KEYS[1]) == ARGV[1] then " +
                            "return redis.call('pexpire', KEYS[1], ARGV[2]) else return 0 end",
                    java.util.List.of(LOCK_KEY), java.util.List.of("owner-A", "1500"));
            boolean stillOwned = "owner-A".equals(jedis.get(LOCK_KEY));
            Long ttl = jedis.pttl(LOCK_KEY);
            Thread.sleep(500); // 原 TTL 已过，但续期后仍在
            boolean aliveAfterOldExpiry = "owner-A".equals(jedis.get(LOCK_KEY));
            boolean otherBlocked = "OK".equals(jedis.set(LOCK_KEY, "owner-B", SetParams.setParams().nx().px(1000)));
            boolean ok = got && renewed != null && renewed == 1L && stillOwned && ttl != null && ttl > 400
                    && aliveAfterOldExpiry && !otherBlocked;
            return report("renew", ok, "renewed=" + renewed + " ttl=" + ttl
                    + " aliveAfterOldExpiry=" + aliveAfterOldExpiry + " otherBlocked=" + otherBlocked);
        }
    }

    private static boolean report(String name, boolean condition, String detail) {
        System.out.println("ASSERT " + name + " " + (condition ? "OK" : "FAIL") + " " + detail);
        return condition;
    }

    private static boolean check(String name, boolean condition) {
        return condition;
    }
}
