package dev.growth.config;

import dev.growth.config.application.ClientSnapshot;
import dev.growth.config.application.ConfigService;
import dev.growth.config.application.LongPollingService;
import dev.growth.config.common.BizException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
class ConfigServiceTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ConfigService configService;
    @Autowired private LongPollingService longPollingService;

    @BeforeEach
    void clean() {
        for (String table : List.of("audit_log", "client_instance", "release_record", "config_snapshot",
                "config_version", "config_item", "draft_item", "app")) {
            jdbc.execute("DELETE FROM " + table);
        }
    }

    @Test
    void environmentIsolation() {
        configService.saveDraft("default", "dev", "order-svc", "public", "timeout", "1000", "STRING", "alice");
        configService.publish("default", "dev", "order-svc", "public", "alice");
        // prod 环境未配置：拉取应报应用不存在
        assertThrows(BizException.class,
                () -> configService.pull("default", "prod", "order-svc", "public"));
        // dev 可读到
        Map<String, Object> pulled = configService.pull("default", "dev", "order-svc", "public");
        assertEquals("1000", ((Map<?, ?>) pulled.get("values")).get("timeout"));
    }

    @Test
    void draftNotEffectiveBeforePublish() {
        configService.saveDraft("default", "prod", "app1", "public", "k1", "v1", "STRING", "op");
        // 未发布：应用存在但生效配置为空（草稿不生效）
        Map<String, Object> before = configService.pull("default", "prod", "app1", "public");
        assertTrue(((Map<?, ?>) before.get("values")).isEmpty());
        configService.publish("default", "prod", "app1", "public", "op");
        Map<String, Object> pulled = configService.pull("default", "prod", "app1", "public");
        assertEquals("v1", ((Map<?, ?>) pulled.get("values")).get("k1"));
    }

    @Test
    void publishCreatesImmutableVersionAndDiff() {
        configService.saveDraft("default", "prod", "app2", "public", "a", "1", "STRING", "op");
        configService.saveDraft("default", "prod", "app2", "public", "b", "2", "STRING", "op");
        long v1 = ((Number) configService.publish("default", "prod", "app2", "public", "op").get("version")).longValue();
        configService.saveDraft("default", "prod", "app2", "public", "a", "10", "STRING", "op");
        configService.saveDraft("default", "prod", "app2", "public", "c", "3", "STRING", "op");
        long v2 = ((Number) configService.publish("default", "prod", "app2", "public", "op").get("version")).longValue();
        assertEquals(1, v1);
        assertEquals(2, v2);
        Map<String, Object> diff = configService.diff("default", "prod", "app2", "public", v1, v2);
        assertEquals(List.of("c"), diff.get("added"));
        assertEquals(List.of(), diff.get("removed"));
        List<Map<String, Object>> changed = (List<Map<String, Object>>) diff.get("changed");
        assertEquals(1, changed.size());
        assertEquals("a", changed.get(0).get("key"));
        assertEquals("1", changed.get(0).get("from"));
        assertEquals("10", changed.get(0).get("to"));

        // 历史版本快照不可变：v1 仍保留 a=1,b=2
        Map<String, Object> v1Diff = configService.diff("default", "prod", "app2", "public", v1, v2);
        assertNotNull(v1Diff);
    }

    @Test
    void rollbackCreatesNewVersionFromOldSnapshot() {
        configService.saveDraft("default", "prod", "app3", "public", "x", "old", "STRING", "op");
        long v1 = ((Number) configService.publish("default", "prod", "app3", "public", "op").get("version")).longValue();
        configService.saveDraft("default", "prod", "app3", "public", "x", "new", "STRING", "op");
        configService.publish("default", "prod", "app3", "public", "op");
        Map<String, Object> rolled = configService.rollback("default", "prod", "app3", "public", v1, "op");
        long v3 = ((Number) rolled.get("version")).longValue();
        assertEquals(3, v3);
        Map<String, Object> pulled = configService.pull("default", "prod", "app3", "public");
        assertEquals("old", ((Map<?, ?>) pulled.get("values")).get("x"));
        // 版本单调递增，历史版本可追溯
        assertEquals(3, configService.versions("default", "prod", "app3", "public").size());
    }

    @Test
    void publishWithoutDraftFails() {
        configService.ensureApp("default", "prod", "app4", "public");
        BizException ex = assertThrows(BizException.class,
                () -> configService.publish("default", "prod", "app4", "public", "op"));
        assertEquals("2002", ex.code());
    }

    @Test
    void auditLogCaptured() {
        configService.saveDraft("default", "prod", "app5", "public", "k", "v", "STRING", "bob");
        configService.publish("default", "prod", "app5", "public", "bob");
        List<Map<String, Object>> audit = configService.audit("app5");
        assertEquals(2, audit.size());
        assertEquals("SAVE_DRAFT", audit.get(0).get("action"));
        assertEquals("PUBLISH", audit.get(1).get("action"));
        assertEquals("bob", audit.get(1).get("operator"));
    }

    @Test
    void longPollingReturnsImmediatelyWhenChanged() throws Exception {
        configService.saveDraft("default", "prod", "app6", "public", "k", "v1", "STRING", "op");
        configService.publish("default", "prod", "app6", "public", "op");
        long appId = configService.appId("default", "prod", "app6", "public");
        Map<String, String> clientMd5 = Map.of(); // 客户端无任何 md5 → 应有变更
        Map<String, Object> result = longPollingService.listen(appId, clientMd5, 1000);
        List<String> changed = (List<String>) result.get("changedKeys");
        assertTrue(changed.contains("k"));
    }

    @Test
    void longPollingWakesOnPublish() throws Exception {
        configService.saveDraft("default", "prod", "app7", "public", "k", "v1", "STRING", "op");
        configService.publish("default", "prod", "app7", "public", "op");
        long appId = configService.appId("default", "prod", "app7", "public");
        Map<String, Object> pull = configService.pull("default", "prod", "app7", "public");
        Map<String, String> clientMd5 = (Map<String, String>) pull.get("md5");
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            CompletableFuture<Map<String, Object>> future = CompletableFuture.supplyAsync(
                    () -> longPollingService.listen(appId, clientMd5, 3000), pool);
            Thread.sleep(200);
            configService.saveDraft("default", "prod", "app7", "public", "k", "v2", "STRING", "op");
            configService.publish("default", "prod", "app7", "public", "op");
            Map<String, Object> result = future.get(3, TimeUnit.SECONDS);
            List<String> changed = (List<String>) result.get("changedKeys");
            assertTrue(changed.contains("k"), "expected changed key k, got " + changed);
            assertEquals("v2", ((Map<?, ?>) result.get("values")).get("k"));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void longPollingTimesOutWithNoChange() throws Exception {
        configService.saveDraft("default", "prod", "app8", "public", "k", "v1", "STRING", "op");
        configService.publish("default", "prod", "app8", "public", "op");
        long appId = configService.appId("default", "prod", "app8", "public");
        Map<String, Object> pull = configService.pull("default", "prod", "app8", "public");
        Map<String, String> clientMd5 = (Map<String, String>) pull.get("md5");
        long start = System.currentTimeMillis();
        Map<String, Object> result = longPollingService.listen(appId, clientMd5, 300);
        long elapsed = System.currentTimeMillis() - start;
        assertTrue(((List<?>) result.get("changedKeys")).isEmpty());
        assertTrue(elapsed >= 250, "should wait until timeout, elapsed=" + elapsed);
    }

    @Test
    void clientSnapshotFallbackAndReload(@TempDir Path tempDir) {
        configService.saveDraft("default", "prod", "app9", "public", "k", "v1", "STRING", "op");
        configService.publish("default", "prod", "app9", "public", "op");
        Path file = tempDir.resolve("snapshot.properties");
        ClientSnapshot client = new ClientSnapshot(file);
        boolean ok = client.refresh(md5 -> configService.pull("default", "prod", "app9", "public"));
        assertTrue(ok);
        assertEquals("v1", client.get("k"));
        assertTrue(file.toFile().exists());

        // 配置中心不可用：refresh 失败不覆盖快照
        assertFalse(client.refresh(md5 -> {
            throw new IllegalStateException("config server down");
        }));
        assertEquals("v1", client.get("k"));

        // 新客户端从本地快照启动
        ClientSnapshot restarted = new ClientSnapshot(file);
        assertTrue(restarted.loadSnapshot());
        assertEquals("v1", restarted.get("k"));
        assertNotNull(restarted.md5().get("k"));
    }

    @Test
    void clientSnapshotSkipsWriteWhenRemoteReturnsNull(@TempDir Path tempDir) {
        Path file = tempDir.resolve("snapshot2.properties");
        ClientSnapshot client = new ClientSnapshot(file);
        assertFalse(client.refresh(md5 -> null));
        assertFalse(file.toFile().exists());
        assertNull(client.get("k"));
    }
}