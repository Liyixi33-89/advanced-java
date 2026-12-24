package dev.growth.scheduler;

import dev.growth.scheduler.application.CooperativeCancelService;
import dev.growth.scheduler.application.JobService;
import dev.growth.scheduler.application.RetryService;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * S-P3 attempt 模型与 Worker 归属：
 * - 每次 claim attempt 递增，首次领取为 1；
 * - 重派后旧 Worker 的迟到 report / ack 被拒绝（worker_id 归属校验）；
 * - 重试回到 WAITING 时 attempt 与 cancel_requested 被重置；
 * - 同一执行被多次领取代次可追溯。
 */
@SpringBootTest
@ActiveProfiles("test")
class AttemptFencingTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private JobService jobService;
    @Autowired private RetryService retryService;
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
    void attemptIncrementsOnEachClaim() {
        jobService.createJob("attempt-job", "attempt", "SHELL", "{}", "CRON", "", 1, 60, 3);
        String execId = triggerOne("attempt-job", LocalDateTime.of(2026, 12, 24, 10, 0, 0));
        assertEquals(0, ((Number) jobService.execution(execId).get("attempt")).intValue(), "attempt starts at 0");

        assertTrue(jobService.claim(execId, "worker-1"));
        assertEquals(1, ((Number) jobService.execution(execId).get("attempt")).intValue());
        assertFalse(jobService.claim(execId, "worker-2"), "already running");

        assertTrue(jobService.report(execId, JobService.STATUS_FAILED, "boom"));
        // 重试回到 WAITING → attempt 归零，下次领取重新计数
        assertTrue(retryService.enqueueRetry(execId, 0, 3, "boom"));
        jdbc.update("UPDATE retry_queue SET retry_at = DATE_SUB(NOW(3), INTERVAL 1 SECOND) WHERE exec_id = ?", execId);
        assertEquals(1, retryService.claimDueRetries(LocalDateTime.now()));
        assertEquals(0, ((Number) jobService.execution(execId).get("attempt")).intValue(), "attempt reset on retry");

        assertTrue(jobService.claim(execId, "worker-2"));
        assertEquals(1, ((Number) jobService.execution(execId).get("attempt")).intValue());
    }

    @Test
    void overdueWorkerReportRejectedAfterReassign() {
        jobService.createJob("fence-job", "fence", "SHELL", "{}", "CRON", "", 1, 60, 3);
        String execId = triggerOne("fence-job", LocalDateTime.of(2026, 12, 24, 10, 10, 0));
        jobService.heartbeat("worker-old", "10.0.0.1:9000", 8);
        assertTrue(jobService.claim(execId, "worker-old"));

        // Worker 宕机 → 重派
        jdbc.update("UPDATE worker SET last_heartbeat = DATE_SUB(NOW(3), INTERVAL 60 SECOND) WHERE worker_id = 'worker-old'");
        retryService.reassignOffline(LocalDateTime.now().minusSeconds(30));
        assertEquals(0, ((Number) jobService.execution(execId).get("status")).intValue(), "back to WAITING");

        // 新 Worker 领取
        assertTrue(jobService.claim(execId, "worker-new"));
        // 旧 Worker 迟到回报：workerId 不匹配 → 被拒绝
        assertFalse(jobService.report(execId, JobService.STATUS_SUCCESS, "late", "worker-old"),
                "old worker report rejected");
        assertEquals(1, ((Number) jobService.execution(execId).get("status")).intValue(), "still RUNNING");
        // 新 Worker 回报成功
        assertTrue(jobService.report(execId, JobService.STATUS_SUCCESS, "", "worker-new"));
        assertEquals(2, ((Number) jobService.execution(execId).get("status")).intValue());
    }

    @Test
    void overdueWorkerCancelAckRejected() {
        jobService.createJob("cancel-owner-job", "cancel-owner", "SHELL", "{}", "CRON", "", 1, 60, 3);
        String execId = triggerOne("cancel-owner-job", LocalDateTime.of(2026, 12, 24, 10, 20, 0));
        jobService.heartbeat("worker-a", "10.0.0.1:9000", 8);
        assertTrue(jobService.claim(execId, "worker-a"));
        // 请求取消后，非持有者不能确认
        assertEquals(1, cancelService.requestCancel(execId));
        assertFalse(cancelService.acknowledgeCancel(execId, "worker-b"), "non-owner ack rejected");
        assertTrue(cancelService.acknowledgeCancel(execId, "worker-a"));
    }

    @Test
    void noWorkerIdStillAcceptedForBackwardCompatibility() {
        jobService.createJob("compat-job", "compat", "SHELL", "{}", "CRON", "", 1, 60, 3);
        String execId = triggerOne("compat-job", LocalDateTime.of(2026, 12, 24, 10, 30, 0));
        assertTrue(jobService.claim(execId, "worker-1"));
        // 不传 workerId 时保持旧语义（兼容既有调用方）
        assertTrue(jobService.report(execId, JobService.STATUS_SUCCESS, ""));
    }

    private String triggerOne(String jobKey, LocalDateTime planned) {
        Map<String, Object> result = jobService.trigger(jobKey, planned, 0, "leader");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> executions = (List<Map<String, Object>>) result.get("executions");
        return String.valueOf(executions.get(0).get("execId"));
    }
}
