package dev.growth.scheduler;

import dev.growth.scheduler.application.JobService;
import dev.growth.scheduler.common.BizException;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
class JobServiceTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private JobService jobService;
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
    void createJobAndRejectDuplicate() {
        jobService.createJob("sync-orders", "同步订单", "SHELL", "{}", "CRON", "0 */5 * * * ?", 2, 60, 3);
        assertEquals(1, jobService.listJobs().size());
        BizException ex = assertThrows(BizException.class, () ->
                jobService.createJob("sync-orders", "dup", "SHELL", "{}", "CRON", "", 1, 60, 3));
        assertEquals("3001", ex.code());
    }

    @Test
    void triggerCreatesOneExecutionPerShardAndIsIdempotent() {
        jobService.createJob("job-a", "job A", "SHELL", "{}", "CRON", "", 3, 60, 3);
        LocalDateTime plan = LocalDateTime.of(2026, 12, 22, 12, 0, 0);
        Map<String, Object> first = jobService.trigger("job-a", plan, 0, "leader-1");
        List<Map<String, Object>> execs = (List<Map<String, Object>>) first.get("executions");
        assertEquals(3, execs.size());
        execs.forEach(e -> assertEquals(true, e.get("created")));

        // 相同计划时间重复触发：不产生新记录
        Map<String, Object> second = jobService.trigger("job-a", plan, 0, "leader-1");
        List<Map<String, Object>> execs2 = (List<Map<String, Object>>) second.get("executions");
        execs2.forEach(e -> assertEquals(false, e.get("created")));
        assertEquals(3, jobService.executions("job-a").size());
    }

    @Test
    void pausedJobCannotBeTriggered() {
        jobService.createJob("job-p", "paused", "SHELL", "{}", "CRON", "", 1, 60, 3);
        jobService.pauseJob("job-p");
        BizException ex = assertThrows(BizException.class,
                () -> jobService.trigger("job-p", LocalDateTime.now(), 0, "leader"));
        assertEquals("2002", ex.code());
    }

    @Test
    void oldFenceTokenIsRejectedByStore() {
        jobService.createJob("job-f", "fenced", "SHELL", "{}", "CRON", "", 1, 60, 3);
        LocalDateTime plan = LocalDateTime.of(2026, 12, 22, 12, 30, 0);
        // 新 Leader token=10 成功
        jobService.trigger("job-f", plan, 10, "leader-new");
        assertTrue(fenceStore.isCurrent("trigger:job-f", 10));
        // 旧 Leader token=5 被拒绝
        BizException ex = assertThrows(BizException.class,
                () -> jobService.trigger("job-f", plan.plusMinutes(1), 5, "leader-old"));
        assertEquals("4001", ex.code());
    }

    @Test
    void claimAndReportStateMachineIsIdempotent() {
        jobService.createJob("job-s", "state", "SHELL", "{}", "CRON", "", 1, 60, 3);
        String execId = String.valueOf(((List<Map<String, Object>>) jobService
                .trigger("job-s", LocalDateTime.of(2026, 12, 22, 13, 0, 0), 0, "leader")
                .get("executions")).get(0).get("execId"));
        assertTrue(jobService.claim(execId, "worker-1"));
        assertFalse(jobService.claim(execId, "worker-2"), "already running");
        assertTrue(jobService.report(execId, JobService.STATUS_SUCCESS, ""));
        assertFalse(jobService.report(execId, JobService.STATUS_FAILED, "late"), "already finished");
        assertEquals(2, ((Number) jobService.execution(execId).get("status")).intValue());
    }

    @Test
    void timeoutReclaimMarksRunningAsTimeout() {
        jobService.createJob("job-t", "timeout", "SHELL", "{}", "CRON", "", 1, 1, 3);
        String execId = String.valueOf(((List<Map<String, Object>>) jobService
                .trigger("job-t", LocalDateTime.of(2026, 12, 22, 13, 10, 0), 0, "leader")
                .get("executions")).get(0).get("execId"));
        assertTrue(jobService.claim(execId, "worker-1"));
        jdbc.update("UPDATE job_execution SET start_time = DATE_SUB(NOW(3), INTERVAL 10 SECOND) WHERE exec_id = ?", execId);
        int reclaimed = jobService.reclaimTimeouts("job-t", 5, LocalDateTime.now());
        assertEquals(1, reclaimed);
        assertEquals(4, ((Number) jobService.execution(execId).get("status")).intValue());
    }

    @Test
    void workerHeartbeatAndOfflineDetection() {
        jobService.heartbeat("worker-1", "10.0.0.1:9000", 8);
        assertEquals(1, jobService.onlineWorkers().size());
        jdbc.update("UPDATE worker SET last_heartbeat = DATE_SUB(NOW(3), INTERVAL 60 SECOND) WHERE worker_id = 'worker-1'");
        assertEquals(1, jobService.markOfflineWorkers(LocalDateTime.now().minusSeconds(30)));
        assertEquals(0, jobService.onlineWorkers().size());
    }
}