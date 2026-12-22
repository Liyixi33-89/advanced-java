package dev.growth.scheduler;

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

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
class RetryAndShardTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private JobService jobService;
    @Autowired private ShardService shardService;
    @Autowired private RetryService retryService;
    @Autowired private FenceStore fenceStore;

    @BeforeEach
    void clean() {
        for (String table : List.of("retry_queue", "job_execution", "job", "worker", "shard_assignment",
                "scheduler_node", "fence_state")) {
            jdbc.execute("DELETE FROM " + table);
        }
        fenceStore.clearAll();
    }

    private String triggerOne(String jobKey, String plan) {
        LocalDateTime planned = LocalDateTime.parse(plan, java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        return String.valueOf(((List<Map<String, Object>>) jobService.trigger(jobKey, planned, 0, "leader")
                .get("executions")).get(0).get("execId"));
    }

    @Test
    void shardAssignmentDistributesAndIncrementsVersion() {
        jobService.createJob("shard-job", "shard", "SHELL", "{}", "CRON", "", 3, 60, 3);
        jobService.heartbeat("worker-1", "10.0.0.1:9000", 8);
        jobService.heartbeat("worker-2", "10.0.0.2:9000", 8);
        Map<String, Object> first = shardService.assign("shard-job");
        assertEquals(1L, first.get("assignVersion"));
        List<Map<String, Object>> assignments = (List<Map<String, Object>>) first.get("assignments");
        assertEquals(3, assignments.size());
        assertEquals("worker-1", assignments.get(0).get("workerId"));
        assertEquals("worker-2", assignments.get(1).get("workerId"));
        assertEquals("worker-1", assignments.get(2).get("workerId"));

        // 再次分配版本递增，旧版本写入被拒绝
        Map<String, Object> second = shardService.assign("shard-job");
        assertEquals(2L, second.get("assignVersion"));
        long jobId = jobService.jobId("shard-job");
        assertFalse(shardService.applyAssignmentIfNewer(jobId, 0, "worker-old", 1), "old assign version rejected");
        assertTrue(shardService.applyAssignmentIfNewer(jobId, 0, "worker-1", 3));
        assertEquals(3, shardService.list("shard-job").size());
    }

    @Test
    void retryEnqueuedAndClaimedBackToWaiting() {
        jobService.createJob("retry-job", "retry", "SHELL", "{}", "CRON", "", 1, 60, 3);
        String execId = triggerOne("retry-job", "2026-12-22 14:00:00");
        assertTrue(jobService.claim(execId, "worker-1"));
        // 执行失败
        assertTrue(jobService.report(execId, JobService.STATUS_FAILED, "boom"));
        assertTrue(retryService.enqueueRetry(execId, 0, 3, "boom"));
        assertEquals(1, retryService.listRetries(execId).size());
        // 未到期不领取
        assertEquals(0, retryService.claimDueRetries(LocalDateTime.now()));
        // 模拟到期
        jdbc.update("UPDATE retry_queue SET retry_at = DATE_SUB(NOW(3), INTERVAL 1 SECOND) WHERE exec_id = ?", execId);
        assertEquals(1, retryService.claimDueRetries(LocalDateTime.now()));
        Map<String, Object> exec = jobService.execution(execId);
        assertEquals(0, ((Number) exec.get("status")).intValue(), "back to WAITING");
        assertEquals(1, ((Number) exec.get("retry_count")).intValue());
        // 可以被重新领取
        assertTrue(jobService.claim(execId, "worker-2"));
    }

    @Test
    void retryMaxReachedGoesDeadLetter() {
        jobService.createJob("dlq-job", "dlq", "SHELL", "{}", "CRON", "", 1, 60, 2);
        String execId = triggerOne("dlq-job", "2026-12-22 14:10:00");
        jobService.claim(execId, "worker-1");
        jobService.report(execId, JobService.STATUS_FAILED, "err-1");
        assertTrue(retryService.enqueueRetry(execId, 0, 2, "err-1"));
        jdbc.update("UPDATE retry_queue SET retry_at = DATE_SUB(NOW(3), INTERVAL 1 SECOND)");
        retryService.claimDueRetries(LocalDateTime.now());
        jobService.claim(execId, "worker-1");
        jobService.report(execId, JobService.STATUS_FAILED, "err-2");
        // retry_count=1 < 2 → 可再重试一次
        assertTrue(retryService.enqueueRetry(execId, 1, 2, "err-2"));
        jdbc.update("UPDATE retry_queue SET retry_at = DATE_SUB(NOW(3), INTERVAL 1 SECOND)");
        retryService.claimDueRetries(LocalDateTime.now());
        jobService.claim(execId, "worker-1");
        jobService.report(execId, JobService.STATUS_FAILED, "err-3");
        // retry_count=2 >= max=2 → 不再入队（死信）
        assertFalse(retryService.enqueueRetry(execId, 2, 2, "err-3"));
        assertEquals(1, retryService.deadLetters("dlq-job").size());
    }

    @Test
    void workerOfflineReleasesRunningExecutions() {
        jobService.createJob("offline-job", "offline", "SHELL", "{}", "CRON", "", 1, 60, 3);
        String execId = triggerOne("offline-job", "2026-12-22 14:20:00");
        jobService.heartbeat("worker-dead", "10.0.0.9:9000", 8);
        jobService.claim(execId, "worker-dead");
        jdbc.update("UPDATE worker SET last_heartbeat = DATE_SUB(NOW(3), INTERVAL 60 SECOND) WHERE worker_id = 'worker-dead'");
        Map<String, Object> result = retryService.reassignOffline(LocalDateTime.now().minusSeconds(30));
        assertEquals(1, result.get("markedOfflineWorkers"));
        List<String> released = (List<String>) result.get("releasedExecutions");
        assertTrue(released.contains(execId));
        Map<String, Object> exec = jobService.execution(execId);
        assertEquals(0, ((Number) exec.get("status")).intValue());
    }

    @Test
    void workerPullsNextWaitingExecution() {
        jobService.createJob("pull-job", "pull", "SHELL", "{}", "CRON", "", 1, 60, 3);
        triggerOne("pull-job", "2026-12-22 14:30:00");
        Map<String, Object> pulled = jobService.pullTask("worker-pull", "pull-job");
        assertNotNull(pulled);
        assertEquals("worker-pull", pulled.get("worker_id"));
        assertEquals(1, ((Number) pulled.get("status")).intValue());
        // 没有更多任务时返回 null
        assertEquals(null, jobService.pullTask("worker-pull", "pull-job"));
    }
}