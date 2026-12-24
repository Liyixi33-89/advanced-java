package dev.growth.trading;

import dev.growth.trading.common.ClusterQuotaClient;
import dev.growth.trading.common.MetricsRegistry;
import dev.growth.trading.common.OrderGuard;
import dev.growth.trading.common.RateLimiter;
import dev.growth.trading.common.RedisRateLimiter;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 集群配额接入 OrderGuard：两实例时每实例只分到总配额一半，总放行量受总配额约束。
 */
class ClusterQuotaOrderGuardTest {
    private String name;

    @BeforeEach
    void setUp() {
        Assumptions.assumeTrue(redisAvailable(), "redis not reachable on 127.0.0.1:6379");
        name = "guard." + UUID.randomUUID().toString().substring(0, 8);
    }

    @Test
    void twoInstancesHalvePerInstanceQuota() {
        ClusterQuotaClient quotaA = new ClusterQuotaClient("127.0.0.1", 6379, "inst-a-" + name, true);
        ClusterQuotaClient quotaB = new ClusterQuotaClient("127.0.0.1", 6379, "inst-b-" + name, true);
        try {
            OrderGuard guardA = new OrderGuard(new RateLimiter(true, 100),
                    new RedisRateLimiter(false, "127.0.0.1", 6379, new RateLimiter(true, 100)),
                    quotaA, new MetricsRegistry(), 10);
            OrderGuard guardB = new OrderGuard(new RateLimiter(true, 100),
                    new RedisRateLimiter(false, "127.0.0.1", 6379, new RateLimiter(true, 100)),
                    quotaB, new MetricsRegistry(), 10);

            // 第一个实例先进入：独占总配额 10
            int allowedA = 0;
            for (int i = 0; i < 20; i++) {
                if (guardA.check() == null) {
                    allowedA++;
                }
            }
            assertTrue(allowedA <= 10, "single instance must not exceed total quota, allowed=" + allowedA);

            // 新实例加入后：总配额 10 被均分为各 5
            int allowedBRound1 = 0;
            for (int i = 0; i < 20; i++) {
                if (guardB.check() == null) {
                    allowedBRound1++;
                }
            }
            assertTrue(allowedBRound1 <= 5, "per-instance quota = total/2, allowed=" + allowedBRound1);
        } finally {
            quotaA.clear(name);
            quotaB.clear(name);
            quotaA.close();
            quotaB.close();
        }
    }

    @Test
    void disabledClusterQuotaUsesLocalPermits() {
        ClusterQuotaClient disabled = new ClusterQuotaClient("127.0.0.1", 6379, "inst-local", false);
        OrderGuard guard = new OrderGuard(new RateLimiter(true, 100),
                new RedisRateLimiter(false, "127.0.0.1", 6379, new RateLimiter(true, 100)),
                disabled, new MetricsRegistry(), 5);
        // 禁用时按本地配额 5；令牌桶初始有 5 个令牌
        int allowed = 0;
        for (int i = 0; i < 10; i++) {
            if (guard.check() == null) {
                allowed++;
            }
        }
        assertEquals(5, allowed, "local permits honored when cluster quota disabled");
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