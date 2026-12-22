package dev.growth.config;

import dev.growth.config.application.ConfigService;
import dev.growth.config.application.GrayReleaseService;
import dev.growth.config.common.RedisPubSub;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
class GrayAndRedisTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ConfigService configService;
    @Autowired private GrayReleaseService grayReleaseService;
    @Autowired private RedisPubSub redisPubSub;

    @BeforeEach
    void clean() {
        for (String table : List.of("audit_log", "client_instance", "release_record", "config_snapshot",
                "config_version", "config_item", "draft_item", "app")) {
            jdbc.execute("DELETE FROM " + table);
        }
    }

    @Test
    void ratioGrayIsStableAndRespectsRatio() {
        int hits = 0;
        for (int i = 0; i < 1000; i++) {
            if (GrayReleaseService.ratioHit("client-" + i, "20")) {
                hits++;
            }
        }
        // 稳定哈希：同一 clientId 结果一致；比例近似 20%（允许区间 15~25）
        assertTrue(hits >= 150 && hits <= 250, "hits=" + hits);
        assertEquals(GrayReleaseService.ratioHit("client-7", "20"), GrayReleaseService.ratioHit("client-7", "20"));
        assertTrue(GrayReleaseService.ratioHit("any", "100"));
        assertFalse(GrayReleaseService.ratioHit("any", "0"));
    }

    @Test
    void grayReleaseMatchingAndClose() {
        configService.saveDraft("default", "prod", "gray-app", "public", "k", "v1", "STRING", "op");
        long v1 = ((Number) configService.publish("default", "prod", "gray-app", "public", "op").get("version")).longValue();
        configService.saveDraft("default", "prod", "gray-app", "public", "k", "v2", "STRING", "op");
        long v2 = ((Number) configService.publish("default", "prod", "gray-app", "public", "op").get("version")).longValue();
        configService.saveDraft("default", "prod", "gray-app", "public", "k", "v3", "STRING", "op");
        long v3 = ((Number) configService.publish("default", "prod", "gray-app", "public", "op").get("version")).longValue();
        long appId = configService.appId("default", "prod", "gray-app", "public");

        // 把 v2 作为灰度（ALL），最新生效是 v3
        grayReleaseService.createGray(appId, v2, "ALL", "", "op");
        assertEquals(v2, grayReleaseService.resolveGrayVersion(appId, "c1", "10.0.0.1", null));

        // RATIO 灰度：先关闭旧的，再以 v2 做 50% 灰度
        grayReleaseService.closeGray(appId);
        grayReleaseService.createGray(appId, v2, "RATIO", "50", "op");
        Map<String, String> labels = new HashMap<>();
        labels.put("env", "canary");
        // IP 匹配
        grayReleaseService.closeGray(appId);
        grayReleaseService.createGray(appId, v2, "IP", "10.0.0.5", "op");
        assertEquals(v2, grayReleaseService.resolveGrayVersion(appId, "c2", "10.0.0.5", null));
        assertNull(grayReleaseService.resolveGrayVersion(appId, "c2", "10.0.0.6", null));
        // TAG 匹配
        grayReleaseService.closeGray(appId);
        grayReleaseService.createGray(appId, v2, "TAG", "canary", "op");
        assertEquals(v2, grayReleaseService.resolveGrayVersion(appId, "c3", "10.0.0.9", labels));
        assertNull(grayReleaseService.resolveGrayVersion(appId, "c3", "10.0.0.9", Map.of("env", "prod")));
        // 快照内容正确
        Map<String, Object> snap = grayReleaseService.snapshotOfVersion(appId, v2);
        assertEquals("v2", ((Map<?, ?>) snap.get("values")).get("k"));
        // 关闭灰度后回落到最新生效版本
        grayReleaseService.closeGray(appId);
        assertNull(grayReleaseService.resolveGrayVersion(appId, "c3", "10.0.0.9", labels));
        assertEquals("v3", ((Map<?, ?>) configService.pull("default", "prod", "gray-app", "public").get("values")).get("k"));
        // 列表含记录
        assertFalse(grayReleaseService.listReleases(appId).isEmpty());
    }

    @Test
    void redisPubSubDeliversMessageWhenRedisAvailable() throws Exception {
        Assumptions.assumeTrue(redisAvailable(), "redis not reachable");
        // 测试用独立实例（启用 redis），不依赖 Spring 默认 disabled 配置
        RedisPubSub sub = new RedisPubSub("127.0.0.1", 6379, true);
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<String> received = new AtomicReference<>();
        sub.addListener((channel, message) -> {
            received.set(message);
            latch.countDown();
        });
        sub.start();
        try {
            Thread.sleep(500);
            boolean published = sub.publish("config:changed", "42");
            assertTrue(published, "publish should succeed");
            assertTrue(latch.await(3, TimeUnit.SECONDS), "subscriber should receive message");
            assertEquals("42", received.get());
        } finally {
            sub.stop();
        }
    }

    @Test
    void redisPublishReturnsFalseWhenUnavailable() {
        RedisPubSub down = new RedisPubSub("127.0.0.1", 6399, true);
        assertFalse(down.publish("config:changed", "1"), "unreachable redis degrades gracefully");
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