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
    void redisUnavailableFallsBackToTotalQuota() {
        ClusterQuotaClient down = new ClusterQuotaClient("127.0.0.1", 6399, "inst-y", true);
        assertEquals(7, down.registerAndGetQuota(name, 7), "fallback total quota");
        assertEquals(0, down.activeInstances(name));
        down.close();
    }

    @Test
    void quotaKeyExistsInRedis() {
        a = new ClusterQuotaClient("127.0.0.1", 6379, "inst-c", true);
        a.registerAndGetQuota(name, 6);
        try (Jedis jedis = new Jedis("127.0.0.1", 6379)) {
            String key = "quota:" + name + ":instances";
            assertTrue(jedis.exists(key));
            assertEquals("6", jedis.hget(key, "inst-c"));
        }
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