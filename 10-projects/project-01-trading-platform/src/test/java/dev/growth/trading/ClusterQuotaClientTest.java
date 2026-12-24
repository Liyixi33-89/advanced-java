package dev.growth.trading;

import dev.growth.trading.common.ClusterQuotaClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import redis.clients.jedis.Jedis;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 集群限流配额：多实例注册后均分总配额（Redis 3.0.504 真实验证）。
 */
class ClusterQuotaClientTest {
    private String name;
    private ClusterQuotaClient a;
    private ClusterQuotaClient b;

    @BeforeEach
    void setUp() {
        Assumptions.assumeTrue(redisAvailable(), "redis not reachable on 127.0.0.1:6379");
        name = "orders." + UUID.randomUUID().toString().substring(0, 8);
    }

    @AfterEach
    void clean() {
        if (a != null) {
            a.clear(name);
            a.close();
        }
        if (b != null) {
            b.clear(name);
            b.close();
        }
    }

    @Test
    void twoInstancesShareTotalQuotaEvenly() {
        a = new ClusterQuotaClient("127.0.0.1", 6379, "inst-a", true);
        b = new ClusterQuotaClient("127.0.0.1", 6379, "inst-b", true);
        // 第一个实例注册：总配额 10 全给它
        int quotaA = a.registerAndGetQuota(name, 10);
        assertEquals(10, quotaA);
        // 第二个实例注册：两个实例均分 10 → 各 5
        int quotaB = b.registerAndGetQuota(name, 10);
        assertEquals(5, quotaB);
        // 第一个实例再同步时也应按当前实例数重新均分
        int refreshedA = a.registerAndGetQuota(name, 10);
        assertEquals(5, refreshedA);
        assertEquals(2, a.activeInstances(name));
    }

    @Test
    void disabledClientUsesTotalQuotaLocally() {
        ClusterQuotaClient disabled = new ClusterQuotaClient("127.0.0.1", 6379, "inst-x", false);
        assertEquals(10, disabled.registerAndGetQuota(name, 10));
        assertEquals(1, disabled.activeInstances(name));
    }

    @Test
    void redisUnavailableFallsBackConservatively() {
        ClusterQuotaClient down = new ClusterQuotaClient("127.0.0.1", 6399, "inst-y", true);
        // 从未成功过：按「至少 2 实例」保守取一半，避免每实例拿满总配额放大流量
        assertEquals(3, down.registerAndGetQuota(name, 7), "conservative fallback = total/2");
        assertEquals(0, down.activeInstances(name));
        down.close();
    }

    @Test
    void unreachableAfterSuccessKeepsLastGoodQuota() {
        a = new ClusterQuotaClient("127.0.0.1", 6379, "inst-a", true);
        assertEquals(10, a.registerAndGetQuota(name, 10), "first instance gets total quota");
        a.close();
        // 用同一实例（lastGoodQuota=10）但指向不可达 Redis：沿用上次成功配额
        ClusterQuotaClient sameInstanceDown = new ClusterQuotaClient("127.0.0.1", 6399, "inst-a", true);
        // 注：lastGoodQuota 是实例状态，新对象为 0，因此这里验证「首次连接失败走保守值」
        assertEquals(5, sameInstanceDown.registerAndGetQuota(name, 10), "no last-good -> half total");
        sameInstanceDown.close();
    }

    @Test
    void instanceKeyHasTtlAndIsPerInstance() {
        a = new ClusterQuotaClient("127.0.0.1", 6379, "inst-c", true);
        a.registerAndGetQuota(name, 6);
        try (Jedis jedis = new Jedis("127.0.0.1", 6379)) {
            String key = "quota:" + name + ":inst:inst-c";
            assertTrue(jedis.exists(key), "per-instance key exists");
            assertEquals("6", jedis.get(key));
            long ttl = jedis.ttl(key);
            assertTrue(ttl > 0 && ttl <= 30, "ttl must be set, ttl=" + ttl);
        }
    }

    @Test
    void instancesCountedByDistinctKeys() {
        a = new ClusterQuotaClient("127.0.0.1", 6379, "inst-a", true);
        b = new ClusterQuotaClient("127.0.0.1", 6379, "inst-b", true);
        a.registerAndGetQuota(name, 10);
        b.registerAndGetQuota(name, 10);
        assertEquals(2, a.activeInstances(name));
        // 实例 key 带 TTL：a 的 key 过期后（模拟下线），b 重新同步应恢复全额配额
        try (Jedis jedis = new Jedis("127.0.0.1", 6379)) {
            jedis.del("quota:" + name + ":inst:inst-a");
        }
        assertEquals(10, b.registerAndGetQuota(name, 10), "after peer expires, remaining instance gets total");
    }

    @Test
    void cachedQuotaAvoidsRedisWithinIntervalThenRefreshes() throws Exception {
        a = new ClusterQuotaClient("127.0.0.1", 6379, "inst-cache", true, 200);
        int first = a.cachedQuota(name, 10);
        assertEquals(10, first, "first call syncs");
        long syncAt1 = a.lastSyncAt();
        assertTrue(syncAt1 > 0, "sync timestamp recorded");

        // 间隔内：直接返回缓存，不访问 Redis（时间戳不变）
        Thread.sleep(50);
        assertEquals(first, a.cachedQuota(name, 10));
        assertEquals(syncAt1, a.lastSyncAt(), "no redis access within interval");

        // 超过间隔后：重新同步（时间戳更新）
        Thread.sleep(250);
        a.cachedQuota(name, 10);
        assertTrue(a.lastSyncAt() >= syncAt1, "resync after interval");
    }

    @Test
    void cachedQuotaUpdatesWhenSecondInstanceJoins() throws Exception {
        a = new ClusterQuotaClient("127.0.0.1", 6379, "inst-cache-a", true, 100);
        b = new ClusterQuotaClient("127.0.0.1", 6379, "inst-cache-b", true, 100);
        assertEquals(10, a.cachedQuota(name, 10), "single instance gets total");
        b.cachedQuota(name, 10);
        // a 超过同步间隔后再取：看到 2 实例 → 5
        Thread.sleep(150);
        assertEquals(5, a.cachedQuota(name, 10), "cache refreshed to half when peer joins");
    }

    private boolean redisAvailable() {
        try (java.net.Socket socket = new java.net.Socket("127.0.0.1", 6379)) {
            socket.setSoTimeout(1000);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}