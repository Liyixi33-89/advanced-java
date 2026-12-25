package dev.growth.config;

import dev.growth.config.application.ConfigService;
import dev.growth.config.application.LongPollingService;
import dev.growth.config.common.ConfigMetrics;
import org.junit.jupiter.api.BeforeEach;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * C-P3 尾项：跨实例丢通知后的「版本追赶」。
 *
 * 场景：客户端订阅长轮询时带上自己的生效 version；若通知丢失（例如 Redis Pub/Sub 丢消息、客户端重启），
 * 客户端下一次长轮询携带旧 version → 服务端发现 version 落后 → 立即返回最新生效配置（catchUp=true），
 * 不需要再等待变更事件，实现最终收敛。
 */
@SpringBootTest
@ActiveProfiles("test")
class ConfigCp3VersionCatchUpTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ConfigService configService;
    @Autowired private LongPollingService longPollingService;
    @Autowired private ConfigMetrics metrics;

    @BeforeEach
    void clean() {
        for (String table : List.of("audit_log", "client_instance", "release_record", "config_snapshot",
                "config_version", "config_item", "draft_item", "app", "tenant_member")) {
            jdbc.execute("DELETE FROM " + table);
        }
        metrics.reset();
    }

    @Test
    void staleVersionCatchesUpImmediatelyWithoutWaitingForEvent() throws Exception {
        configService.saveDraft("default", "prod", "catchup-app", "public", "k", "v1", "STRING", "alice");
        configService.publish("default", "prod", "catchup-app", "public", "alice");
        long appId = configService.appId("default", "prod", "catchup-app", "public");
        long currentVersion = configService.latestVersionOf(appId);
        assertEquals(1, currentVersion);

        // 客户端声称自己还在 version=0（落后）：应当立即返回，不等 5s 超时
        long begin = System.currentTimeMillis();
        CompletableFuture<Map<String, Object>> future =
                longPollingService.listenAsync(appId, Map.of(), 5_000, 0L);
        Map<String, Object> result = future.get(2, TimeUnit.SECONDS);
        long elapsed = System.currentTimeMillis() - begin;

        assertTrue(Boolean.TRUE.equals(result.get("catchUp")), "catchUp flag must be true");
        assertNotNull(result.get("values"), "latest values included");
        assertEquals("v1", ((Map<?, ?>) result.get("values")).get("k"));
        assertEquals(1L, ((Number) result.get("version")).longValue());
        assertTrue(elapsed < 1_500, "must return immediately, elapsed=" + elapsed);
        assertEquals(1, metrics.count("longpoll.catch_up"));
        assertEquals(0, metrics.activeLongPolls(), "catch-up listener not left pending");
    }

    @Test
    void notificationLostAfterClientRestartIsConvergedByNextPoll() throws Exception {
        configService.saveDraft("default", "prod", "lost-app", "public", "k", "v1", "STRING", "alice");
        configService.publish("default", "prod", "lost-app", "public", "alice");
        long appId = configService.appId("default", "prod", "lost-app", "public");

        // 客户端拿到 v1 时的 md5 与 version
        Map<String, Object> pulled = configService.pullByAppId(appId);
        long clientVersion = ((Number) pulled.get("version")).longValue();
        @SuppressWarnings("unchecked")
        Map<String, String> clientMd5 = (Map<String, String>) pulled.get("md5");

        // 服务端继续发布 v2（此时客户端「收不到通知」：模拟 Pub/Sub 丢消息）
        configService.saveDraft("default", "prod", "lost-app", "public", "k", "v2", "STRING", "alice");
        configService.publish("default", "prod", "lost-app", "public", "alice");

        // 客户端下一次长轮询仍带着旧 version 与旧 md5
        CompletableFuture<Map<String, Object>> future =
                longPollingService.listenAsync(appId, clientMd5, 5_000, clientVersion);
        Map<String, Object> result = future.get(2, TimeUnit.SECONDS);
        assertTrue(Boolean.TRUE.equals(result.get("catchUp")));
        @SuppressWarnings("unchecked")
        List<String> changedKeys = (List<String>) result.get("changedKeys");
        assertTrue(changedKeys.contains("k"), "client must be told k changed");
        assertEquals("v2", ((Map<?, ?>) result.get("values")).get("k"), "client gets latest v2");
        assertEquals(clientVersion + 1, ((Number) result.get("version")).longValue());
    }

    @Test
    void upToDateVersionDoesNotCatchUpAndWaitsForEvent() throws Exception {
        configService.saveDraft("default", "prod", "fresh-app", "public", "k", "v1", "STRING", "alice");
        configService.publish("default", "prod", "fresh-app", "public", "alice");
        long appId = configService.appId("default", "prod", "fresh-app", "public");
        long currentVersion = configService.latestVersionOf(appId);
        Map<String, Object> pulled = configService.pullByAppId(appId);
        @SuppressWarnings("unchecked")
        Map<String, String> md5 = (Map<String, String>) pulled.get("md5");

        // 客户端 version 与当前一致：不追赶，挂起等待
        CompletableFuture<Map<String, Object>> future =
                longPollingService.listenAsync(appId, md5, 5_000, currentVersion);
        assertFalse(future.isDone(), "up-to-date client must wait for event");
        assertEquals(1, metrics.activeLongPolls());
        assertEquals(0, metrics.count("longpoll.catch_up"));

        // 发布 v2 后唤醒
        configService.saveDraft("default", "prod", "fresh-app", "public", "k", "v2", "STRING", "alice");
        configService.publish("default", "prod", "fresh-app", "public", "alice");
        Map<String, Object> result = future.get(3, TimeUnit.SECONDS);
        assertTrue(((List<?>) result.get("changedKeys")).contains("k"));
        assertEquals(1, metrics.count("longpoll.woke"));
    }

    @Test
    void nullVersionKeepsLegacyBehavior() throws Exception {
        configService.saveDraft("default", "prod", "legacy-app", "public", "k", "v1", "STRING", "alice");
        configService.publish("default", "prod", "legacy-app", "public", "alice");
        long appId = configService.appId("default", "prod", "legacy-app", "public");
        @SuppressWarnings("unchecked")
        Map<String, String> md5 = (Map<String, String>) configService.pullByAppId(appId).get("md5");

        // 不带 version（null）：旧行为，挂起等待（无变更时超时返回空）
        CompletableFuture<Map<String, Object>> future =
                longPollingService.listenAsync(appId, md5, 300, null);
        Map<String, Object> result = future.get(3, TimeUnit.SECONDS);
        assertFalse(Boolean.TRUE.equals(result.get("catchUp")));
        assertTrue(((List<?>) result.get("changedKeys")).isEmpty());
        assertEquals(0, metrics.count("longpoll.catch_up"));
    }
}