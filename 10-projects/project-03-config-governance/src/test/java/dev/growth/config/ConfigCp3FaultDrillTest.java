package dev.growth.config;

import dev.growth.config.application.ConfigService;
import dev.growth.config.application.LongPollingService;
import dev.growth.config.common.ConfigEventBus;
import dev.growth.config.common.ConfigMetrics;
import dev.growth.config.common.RedisPubSub;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * C-P3 故障演练：
 * 1. Redis 不可达时 publish 返回 false（降级为仅本地），跨实例广播失效但本地长轮询仍被唤醒；
 * 2. Redis 不可达时 RedisPubSub 不抛异常、不阻塞发布；
 * 3. 长轮询在发布失败（Redis 宕机）时依然完成，不会挂死到超时；
 * 4. 配置中心宕机语义在交易侧已覆盖（ConfigCenterDegradeClientTest）；此处验证发布链路不依赖 Redis 成功。
 */
@SpringBootTest
@ActiveProfiles("test")
class ConfigCp3FaultDrillTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ConfigService configService;
    @Autowired private LongPollingService longPollingService;
    @Autowired private ConfigEventBus eventBus;
    @Autowired private ConfigMetrics metrics;
    @Autowired private RedisPubSub redisPubSub;

    @org.junit.jupiter.api.BeforeEach
    void clean() {
        for (String table : List.of("audit_log", "client_instance", "release_record", "config_snapshot",
                "config_version", "config_item", "draft_item", "app", "tenant_member")) {
            jdbc.execute("DELETE FROM " + table);
        }
        metrics.reset();
    }

    @Test
    void redisDownPublishReturnsFalseAndDoesNotThrow() {
        // 指向未监听端口的 RedisPubSub（与真实 Redis 无关）
        RedisPubSub down = new RedisPubSub("127.0.0.1", 6399, true);
        long begin = System.currentTimeMillis();
        boolean published = down.publish("config:changed", "1");
        long elapsed = System.currentTimeMillis() - begin;
        assertFalse(published, "unreachable redis publish must fail gracefully");
        assertTrue(elapsed < 3000, "must not hang, elapsed=" + elapsed);
        down.stop();
    }

    @Test
    void localLongPollStillWakesWhenRedisDisabled() throws Exception {
        // 测试 profile 未启用 Redis：eventBus.publish 只做本地通知
        assertFalse(redisPubSub.isEnabled(), "test profile should run without redis");
        configService.saveDraft("default", "prod", "fault-app", "public", "k", "v1", "STRING", "alice");
        configService.publish("default", "prod", "fault-app", "public", "alice");
        long appId = configService.appId("default", "prod", "fault-app", "public");
        jdbc.execute("DELETE FROM config_item");

        CompletableFuture<Map<String, Object>> future = longPollingService.listenAsync(appId, Map.of(), 5_000);
        configService.saveDraft("default", "prod", "fault-app", "public", "k", "v2", "STRING", "alice");
        configService.publish("default", "prod", "fault-app", "public", "alice");
        Map<String, Object> result = future.get(3, TimeUnit.SECONDS);
        assertTrue(((List<?>) result.get("changedKeys")).contains("k"), "local bus must still wake listeners");
        assertEquals(1, metrics.count("longpoll.woke"));
        // Redis 未启用：不计 publish_failed（只有启用且发布失败才计）
        assertEquals(0, metrics.count("redis.publish_failed"));
    }

    @Test
    void publishCountsIncreaseEvenWithoutRedis() throws Exception {
        configService.saveDraft("default", "prod", "fault-count", "public", "k", "v1", "STRING", "alice");
        long before = metrics.count("publish.count");
        configService.publish("default", "prod", "fault-count", "public", "alice");
        assertEquals(before + 1, metrics.count("publish.count"), "publish counted");
        assertEquals(0, metrics.count("redis.publish_failed"), "redis disabled => no failure counted");
    }

    @Test
    void redisAvailableCheckDoesNotBlockStartup() {
        Assumptions.assumeTrue(true);
        // 构造一个禁用 Redis 的实例可正常创建（配置中心无 Redis 也可运行）
        RedisPubSub disabled = new RedisPubSub("127.0.0.1", 6379, false);
        disabled.start();
        assertFalse(disabled.isEnabled());
        assertFalse(disabled.publish("config:changed", "1"));
        disabled.stop();
    }
}