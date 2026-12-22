package dev.growth.config;

import dev.growth.config.application.BatchReleaseService;
import dev.growth.config.application.ClientInstanceService;
import dev.growth.config.application.ConfigService;
import dev.growth.config.application.GrayReleaseService;
import dev.growth.config.application.TenantGuard;
import dev.growth.config.common.BizException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * C-P2：分批发布 + 客户端实例上报/生效验证 + 最小多租户权限。
 */
@SpringBootTest
@ActiveProfiles("test")
class ConfigCp2Test {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ConfigService configService;
    @Autowired private BatchReleaseService batchReleaseService;
    @Autowired private ClientInstanceService clientInstanceService;
    @Autowired private TenantGuard tenantGuard;
    @Autowired private GrayReleaseService grayReleaseService;

    @BeforeEach
    void clean() {
        for (String table : List.of("audit_log", "client_instance", "release_record", "config_snapshot",
                "config_version", "config_item", "draft_item", "app", "tenant_member")) {
            jdbc.execute("DELETE FROM " + table);
        }
        tenantGuard.revokeAll();
    }

    @Test
    void bucketIsStableAndDistributes() {
        int total = 4;
        int[] counts = new int[total];
        for (int i = 0; i < 1000; i++) {
            int bucket = BatchReleaseService.bucketOf("client-" + i, total);
            counts[bucket]++;
            assertEquals(bucket, BatchReleaseService.bucketOf("client-" + i, total), "bucket must be stable");
        }
        for (int c : counts) {
            assertTrue(c >= 150 && c <= 350, "bucket distribution should be roughly even, got " + c);
        }
    }

    @Test
    void batchReleaseProgressiveRollout() {
        configService.saveDraft("default", "prod", "batch-app", "public", "k", "v1", "STRING", "op");
        long v1 = ((Number) configService.publish("default", "prod", "batch-app", "public", "op").get("version")).longValue();
        configService.saveDraft("default", "prod", "batch-app", "public", "k", "v2", "STRING", "op");
        long v2 = ((Number) configService.publish("default", "prod", "batch-app", "public", "op").get("version")).longValue();
        long appId = configService.appId("default", "prod", "batch-app", "public");
        assertEquals(2, v2);

        Map<String, Object> started = batchReleaseService.startBatch(appId, v1, 2, "op");
        long releaseId = ((Number) started.get("releaseId")).longValue();
        assertEquals(0, started.get("released"));
        // 初始 0 批：所有客户端命中最新生效版本 v2
        assertNull(batchReleaseService.resolveBatchVersion(appId, "client-a"));

        // 推进第 1 批：bucket 0 命中 v1，其余仍为 v2
        Map<String, Object> adv1 = batchReleaseService.advanceBatch(releaseId, "op");
        assertEquals(1, adv1.get("released"));
        int hit1 = 0;
        for (int i = 0; i < 100; i++) {
            Long resolved = batchReleaseService.resolveBatchVersion(appId, "client-" + i);
            if (resolved != null) {
                assertEquals(v1, resolved);
                hit1++;
            }
        }
        assertTrue(hit1 > 20 && hit1 < 80, "about half of clients should hit v1, hit=" + hit1);

        // 推进第 2 批：全部客户端命中 v1，状态 SUCCESS
        Map<String, Object> adv2 = batchReleaseService.advanceBatch(releaseId, "op");
        assertEquals(2, adv2.get("released"));
        assertEquals("SUCCESS", adv2.get("status"));
        for (int i = 0; i < 20; i++) {
            assertEquals(v1, batchReleaseService.resolveBatchVersion(appId, "client-" + i));
        }
        // 再推进应被拒绝（已结束）
        BizException ex = assertThrows(BizException.class, () -> batchReleaseService.advanceBatch(releaseId, "op"));
        assertEquals("2002", ex.code());
    }

    @Test
    void batchAbortRollsBackToLatest() {
        configService.saveDraft("default", "prod", "batch-abort", "public", "k", "v1", "STRING", "op");
        long v1 = ((Number) configService.publish("default", "prod", "batch-abort", "public", "op").get("version")).longValue();
        configService.saveDraft("default", "prod", "batch-abort", "public", "k", "v2", "STRING", "op");
        configService.publish("default", "prod", "batch-abort", "public", "op");
        long appId = configService.appId("default", "prod", "batch-abort", "public");

        long releaseId = ((Number) batchReleaseService.startBatch(appId, v1, 3, "op").get("releaseId")).longValue();
        batchReleaseService.advanceBatch(releaseId, "op");
        assertNotNull(batchReleaseService.resolveBatchVersion(appId, "client-0"));
        // 中止：FAILED + 自动关闭（回滚到最新生效版本）
        Map<String, Object> aborted = batchReleaseService.abortBatch(releaseId, "verify failed", "op");
        assertEquals("FAILED", aborted.get("status"));
        assertTrue(((Number) aborted.get("autoRollbackClosed")).intValue() >= 1);
        assertNull(batchReleaseService.resolveBatchVersion(appId, "client-0"));
        assertEquals("v2", ((Map<?, ?>) configService.pull("default", "prod", "batch-abort", "public").get("values")).get("k"));
    }

    @Test
    void batchTargetMustBePublishedVersion() {
        configService.saveDraft("default", "prod", "batch-bad", "public", "k", "v1", "STRING", "op");
        configService.publish("default", "prod", "batch-bad", "public", "op");
        long appId = configService.appId("default", "prod", "batch-bad", "public");
        BizException ex = assertThrows(BizException.class,
                () -> batchReleaseService.startBatch(appId, 99, 2, "op"));
        assertEquals("2001", ex.code());
        BizException badTotal = assertThrows(BizException.class,
                () -> batchReleaseService.startBatch(appId, 1, 0, "op"));
        assertEquals("1001", badTotal.code());
    }

    @Test
    void clientReportAndEffectiveVerification() {
        configService.saveDraft("default", "prod", "client-app", "public", "k", "v1", "STRING", "op");
        configService.publish("default", "prod", "client-app", "public", "op");
        long appId = configService.appId("default", "prod", "client-app", "public");

        clientInstanceService.report(appId, "c1", "10.0.0.1", 1);
        clientInstanceService.report(appId, "c2", "10.0.0.2", 1);
        clientInstanceService.report(appId, "c3", "10.0.0.3", 0);
        Map<String, Object> verify = clientInstanceService.verifyEffective(appId, 1);
        assertEquals(3, verify.get("totalClients"));
        assertEquals(2, verify.get("onTargetClients"));
        assertFalse((Boolean) verify.get("effective"));
        @SuppressWarnings("unchecked")
        Map<Long, Integer> dist = (Map<Long, Integer>) verify.get("distribution");
        assertEquals(2, dist.get(1L));
        assertEquals(1, dist.get(0L));
        assertEquals(1, clientInstanceService.staleClients(appId, 1).size());

        // c3 升级后全部生效
        clientInstanceService.report(appId, "c3", "10.0.0.3", 1);
        Map<String, Object> verify2 = clientInstanceService.verifyEffective(appId, 1);
        assertTrue((Boolean) verify2.get("effective"));
    }

    @Test
    void tenantEnforcementBlocksUnauthorizedWrite() {
        // 默认 enforce=false（见 application-test.yml）：未授权也可写
        assertFalse(tenantGuard.isEnforce());
        tenantGuard.requireWrite("tenant-a", "alice");

        // 打开强制模式：未授权写被拒；授权 OWNER 后可写；ADMIN 可写任意租户
        setEnforce(true);
        try {
            BizException ex = assertThrows(BizException.class, () -> tenantGuard.requireWrite("tenant-a", "alice"));
            assertEquals("2003", ex.code());
            tenantGuard.grant("tenant-a", "alice", "OWNER");
            tenantGuard.requireWrite("tenant-a", "alice");
            BizException crossTenant = assertThrows(BizException.class,
                    () -> tenantGuard.requireWrite("tenant-b", "alice"));
            assertEquals("2003", crossTenant.code());
            tenantGuard.grant("tenant-a", "admin", "ADMIN");
            tenantGuard.requireWrite("tenant-b", "admin");
            assertEquals(2, tenantGuard.members("tenant-a").size());
        } finally {
            setEnforce(false);
        }
    }

    private void setEnforce(boolean value) {
        try {
            java.lang.reflect.Field field = TenantGuard.class.getDeclaredField("enforce");
            field.setAccessible(true);
            field.set(tenantGuard, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}