package dev.growth.scheduler;

import dev.growth.scheduler.application.ConsistentHashRing;
import dev.growth.scheduler.application.CooperativeCancelService;
import dev.growth.scheduler.application.JobService;
import dev.growth.scheduler.application.RetryService;
import dev.growth.scheduler.application.ShardService;
import dev.growth.scheduler.coordination.FenceStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * S-P3：一致性哈希分片重平衡 + 协作式超时中断。
 */
@SpringBootTest
@ActiveProfiles("test")
class Spark3Test {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private JobService jobService;
    @Autowired private ShardService shardService;
    @Autowired private CooperativeCancelService cancelService;
    @Autowired private FenceStore fenceStore;

    @BeforeEach
    void clean() {
        for (String table : List.of("retry_queue", "job_execution", "job", "worker", "shard_assignment",
                "scheduler_node", "fence_state")) {
            jdbc.execute("DELETE FROM " + table);
        }
        fenceStore.clearAll();
    }

    @Test
    void consistentHashRingIsStableAndMinimalMigrationOnWorkerJoin() {
        ConsistentHashRing ring3 = new ConsistentHashRing(160, List.of("w1", "w2", "w3"));
        Map<String, String> before = new java.util.LinkedHashMap<>();
        for (int i = 0; i < 100; i++) {
            before.put("shard-" + i, ring3.ownerOf("shard-" + i));
        }
        // 同一环多次查询结果一致
        assertEquals(before.get("shard-0"), ring3.ownerOf("shard-0"));
        ConsistentHashRing ring4 = new ConsistentHashRing(160, List.of("w1", "w2", "w3", "w4"));
        int moved = 0;
        for (int i = 0; i < 100; i++) {
            String now = ring4.ownerOf("shard-" + i);
            if (!now.equals(before.get("shard-" + i))) {
                moved++;
            }
        }
        assertTrue(moved > 0 && moved < 40, "adding a worker should move only a fraction, moved=" + moved);
    }

    @Test
    void removeWorkerFromRingMovesOnlyItsShards() {
        ConsistentHashRing ring = new ConsistentHashRing(160, List.of("w1", "w2", "w3"));
        int w2Shards = 0;
        for (int i = 0; i < 100; i++) {
            if ("w2".equals(ring.ownerOf("shard-" + i))) {
                w2Shards++;
            }
        }
        ring.remove("w2");
        for (int i = 0; i < 100; i++) {
            assertFalse("w2".equals(ring.ownerOf("shard-" + i)));
        }
        assertTrue(w2Shards > 0, "w2 should own some shards initially");
    }

    @Test
    void rebalanceMigratesOnlyNecessaryShards() {
        jobService.createJob("rebalance-job", "rebalance", "SHELL", "{}", "CRON", "", 8, 60, 3);
        jobService.heartbeat("w1", "10.0.0.1:9000", 8);
        jobService.heartbeat("w2", "10.0.0.2:9000", 8);
        Map<String, Object> first = shardService.rebalance("rebalance-job");
        assertEquals(1L, first.get("assignVersion"));
        assertEquals(8, shardService.list("rebalance-job").size());

        // 新增 w3 后再重平衡：只迁移少量分片，版本递增
        jobService.heartbeat("w3", "10.0.0.3:9000", 8);
        Map<String, Object> second = shardService.rebalance("rebalance-job");
        assertEquals(2L, second.get("assignVersion"));
        List<Map<String, Object>> moved = (List<Map<String, Object>>) second.get("moved");
        int movedCount = moved == null ? 0 : moved.size();
        int unchanged = ((Number) second.get("unchanged")).intValue();
        assertEquals(8, movedCount + unchanged);
        assertTrue(movedCount < 8, "should not move all shards, moved=" + movedCount);
        for (Map<String, Object> m : moved) {
            assertNotNull(m.get("from"));
            assertNotNull(m.get("to"));
        }
    }

    @Test
    void rebalanceFailsWhenNoOnlineWorkers() {
        jobService.createJob("no-worker-job", "no-worker", "SHELL", "{}", "CRON", "", 4, 60, 3);
        dev.growth.scheduler.common.BizException ex = org.junit.jupiter.api.Assertions.assertThrows(
                dev.growth.scheduler.common.BizException.class, () -> shardService.rebalance("no-worker-job"));
        assertEquals("4002", ex.code());
    }

    @Test
    void cooperativeCancelRequestsAndWorkerAcknowledges() {
        jobService.createJob("cancel-job", "cancel", "SHELL", "{}", "CRON", "", 1, 60, 3);
        String execId = String.valueOf(((List<Map<String, Object>>) jobService
                .trigger("cancel-job", LocalDateTime.of(2026, 12, 22, 15, 0, 0), 0, "leader")
                .get("executions")).get(0).get("execId"));
        jobService.claim(execId, "worker-1");
        assertFalse(cancelService.shouldStop(execId));
        // 调度侧请求协作取消
        assertEquals(1, cancelService.requestCancel(execId));
        assertTrue(cancelService.shouldStop(execId));
        // Worker 安全停止点检查后收尾
        assertTrue(cancelService.acknowledgeCancel(execId, "worker-1"));
        Map<String, Object> status = cancelService.status(execId);
        assertEquals(5, ((Number) status.get("status")).intValue());
        assertEquals(1, ((Number) status.get("cancelRequested")).intValue());
        // 重复确认被拒绝（幂等）
        assertFalse(cancelService.acknowledgeCancel(execId, "worker-1"));
    }

    @Test
    void cooperativeCancelOnlyAppliesToRunningExecutions() {
        jobService.createJob("cancel-waiting", "cancel-waiting", "SHELL", "{}", "CRON", "", 1, 60, 3);
        String execId = String.valueOf(((List<Map<String, Object>>) jobService
                .trigger("cancel-waiting", LocalDateTime.of(2026, 12, 22, 15, 10, 0), 0, "leader")
                .get("executions")).get(0).get("execId"));
        // WAITING(0) 状态下请求取消应无效（只对 RUNNING 生效）
        assertEquals(0, cancelService.requestCancel(execId));
        assertFalse(cancelService.shouldStop(execId));
    }

    @Test
    void timeoutRequestsCancelForRunningExecutions() {
        jobService.createJob("timeout-cancel", "timeout-cancel", "SHELL", "{}", "CRON", "", 1, 5, 3);
        String execId = String.valueOf(((List<Map<String, Object>>) jobService
                .trigger("timeout-cancel", LocalDateTime.of(2026, 12, 22, 15, 20, 0), 0, "leader")
                .get("executions")).get(0).get("execId"));
        jobService.claim(execId, "worker-1");
        jdbc.update("UPDATE job_execution SET start_time = DATE_SUB(NOW(3), INTERVAL 30 SECOND) WHERE exec_id = ?", execId);
        assertEquals(1, cancelService.requestCancelForTimeouts("timeout-cancel", 5, LocalDateTime.now()));
        assertTrue(cancelService.shouldStop(execId));
        assertNull(cancelService.status("not-exist").get("execId"));
    }
}