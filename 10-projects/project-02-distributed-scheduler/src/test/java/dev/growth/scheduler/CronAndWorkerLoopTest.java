package dev.growth.scheduler;

import dev.growth.scheduler.application.CronExpression;
import dev.growth.scheduler.application.CronScheduler;
import dev.growth.scheduler.application.JobService;
import dev.growth.scheduler.application.WorkerExecutor;
import dev.growth.scheduler.coordination.EtcdLeaderElector;
import dev.growth.scheduler.coordination.FenceStore;
import dev.growth.scheduler.coordination.LeaderLeaseKeeper;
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
 * S-P3 Cron 调度循环 + Worker 执行循环（含协作取消接入执行循环）。
 */
@SpringBootTest
@ActiveProfiles("test")
class CronAndWorkerLoopTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private JobService jobService;
    @Autowired private CronScheduler cronScheduler;
    @Autowired private WorkerExecutor workerExecutor;
    @Autowired private EtcdLeaderElector elector;
    @Autowired private LeaderLeaseKeeper leaseKeeper;
    @Autowired private FenceStore fenceStore;

    @BeforeEach
    void clean() {
        for (String table : List.of("retry_queue", "job_execution", "job", "worker", "shard_assignment",
                "scheduler_node", "fence_state")) {
            jdbc.execute("DELETE FROM " + table);
        }
        fenceStore.clearAll();
        // 确保本节点成为 leader（测试后清理）
        elector.resign();
        long token = elector.campaign(leaseKeeper.nodeId());
        assertTrue(token > 0, "campaign must succeed with etcd running");
        leaseKeeper.tick(); // 续约一次，确保租约有效
    }

    @Test
    void cronParsesAndComputesNextFireTimes() {
        CronExpression everyMinute = CronExpression.parse("0 * * * * ?");
        LocalDateTime base = LocalDateTime.of(2026, 12, 24, 10, 0, 30);
        assertEquals(LocalDateTime.of(2026, 12, 24, 10, 1, 0), everyMinute.nextAfter(base));

        CronExpression every5Min = CronExpression.parse("0 */5 * * * ?");
        assertEquals(LocalDateTime.of(2026, 12, 24, 10, 5, 0), every5Min.nextAfter(base));

        CronExpression fiveField = CronExpression.parse("*/10 * * * *");
        assertEquals(LocalDateTime.of(2026, 12, 24, 10, 10, 0), fiveField.nextAfter(base));

        CronExpression specific = CronExpression.parse("0 15 9 * * ?");
        assertEquals(LocalDateTime.of(2026, 12, 25, 9, 15, 0), specific.nextAfter(base));
    }

    @Test
    void cronRejectsInvalidExpression() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> CronExpression.parse("bad expr"));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> CronExpression.parse("0 99 * * * ?"));
    }

    @Test
    void cronTickTriggersDueJobOncePerPlannedMinute() {
        jobService.createJob("cron-job", "cron", "LOG", "{}", "CRON", "0 * * * * ?", 1, 60, 3);
        LocalDateTime now = LocalDateTime.of(2026, 12, 24, 10, 5, 10);
        Map<String, Object> first = cronScheduler.tick(now);
        @SuppressWarnings("unchecked")
        List<String> triggered = (List<String>) first.get("triggered");
        assertTrue(triggered.contains("cron-job@2026-12-24T10:05"), "expected trigger at 10:05, got " + triggered);

        // 同一分钟再次 tick：幂等不重复触发（已生成 exec）
        Map<String, Object> second = cronScheduler.tick(now);
        @SuppressWarnings("unchecked")
        List<String> triggered2 = (List<String>) second.get("triggered");
        assertFalse(triggered2.contains("cron-job@2026-12-24T10:05"), "must not duplicate trigger");

        // 下一分钟再次触发
        LocalDateTime nextMinute = now.plusMinutes(1);
        Map<String, Object> third = cronScheduler.tick(nextMinute);
        @SuppressWarnings("unchecked")
        List<String> triggered3 = (List<String>) third.get("triggered");
        assertTrue(triggered3.contains("cron-job@2026-12-24T10:06"), "expected next minute trigger");
    }

    @Test
    void cronTickRequiresLeader() {
        jobService.createJob("cron-leader-job", "cron", "LOG", "{}", "CRON", "0 * * * * ?", 1, 60, 3);
        elector.resign(); // 本节点不再是 leader
        Map<String, Object> result = cronScheduler.tick(LocalDateTime.of(2026, 12, 24, 10, 5, 0));
        assertEquals(true, result.get("notLeader"));
        @SuppressWarnings("unchecked")
        List<String> triggered = (List<String>) result.get("triggered");
        assertTrue(triggered.isEmpty(), "non-leader must not trigger");
    }

    @Test
    void cronRespectsMisfireWindow() {
        // 每天 09:00 触发：在 10:30 扫描时最近一次计划时间是 09:00，超出 60s 窗口 → 不补触发
        jobService.createJob("cron-misfire-job", "misfire", "LOG", "{}", "CRON", "0 0 9 * * ?", 1, 60, 3);
        Map<String, Object> result = cronScheduler.tick(LocalDateTime.of(2026, 12, 24, 10, 30, 0));
        @SuppressWarnings("unchecked")
        List<String> triggered = (List<String>) result.get("triggered");
        assertTrue(triggered.isEmpty(), "stale schedule beyond misfire window must not fire, got " + triggered);
        // 恰好 09:00 附近扫描：在窗口内 → 触发
        Map<String, Object> onTime = cronScheduler.tick(LocalDateTime.of(2026, 12, 24, 9, 0, 30));
        @SuppressWarnings("unchecked")
        List<String> triggeredOnTime = (List<String>) onTime.get("triggered");
        assertTrue(triggeredOnTime.contains("cron-misfire-job@2026-12-24T09:00"),
                "within window must fire, got " + triggeredOnTime);
    }

    @Test
    void workerExecutesSuccessHandler() {
        jobService.createJob("worker-log-job", "log", "LOG", "{}", "CRON", "", 1, 60, 3);
        triggerOne("worker-log-job", LocalDateTime.of(2026, 12, 24, 10, 0, 0));
        Map<String, Object> result = workerExecutor.executeOne("worker-1", "worker-log-job");
        assertNotNull(result);
        assertEquals("SUCCESS", result.get("status"));
        Map<String, Object> exec = jobService.execution(String.valueOf(result.get("execId")));
        assertEquals(2, ((Number) exec.get("status")).intValue(), "SUCCESS(2)");
        assertEquals("worker-1", exec.get("worker_id"));
    }

    @Test
    void workerFailureEnqueuesRetry() {
        jobService.createJob("worker-fail-job", "fail", "FAIL", "{}", "CRON", "", 1, 60, 2);
        triggerOne("worker-fail-job", LocalDateTime.of(2026, 12, 24, 10, 1, 0));
        Map<String, Object> result = workerExecutor.executeOne("worker-1", "worker-fail-job");
        assertEquals("FAILED", result.get("status"));
        Map<String, Object> exec = jobService.execution(String.valueOf(result.get("execId")));
        assertEquals(3, ((Number) exec.get("status")).intValue(), "FAILED(3)");
        Integer retries = jdbc.queryForObject("SELECT COUNT(*) FROM retry_queue WHERE exec_id = ?",
                Integer.class, String.valueOf(result.get("execId")));
        assertEquals(1, retries, "failure must enqueue retry");
    }

    @Test
    void workerSleepHandlerHonorsCooperativeCancel() throws Exception {
        jobService.createJob("worker-sleep-job", "sleep", "SLEEP", "{\"ms\":5000}", "CRON", "", 1, 60, 3);
        triggerOne("worker-sleep-job", LocalDateTime.of(2026, 12, 24, 10, 2, 0));
        // 先拉取任务（模拟 Worker 领取）
        Map<String, Object> task = jobService.pullTask("worker-1", "worker-sleep-job");
        assertNotNull(task);
        String execId = String.valueOf(task.get("exec_id"));

        // 后台线程执行；主线程 300ms 后请求取消
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            java.util.concurrent.Future<Map<String, Object>> future = pool.submit(
                    () -> workerExecutor.execute("worker-1", task));
            Thread.sleep(300);
            jdbc.update("UPDATE job_execution SET cancel_requested = 1 WHERE exec_id = ?", execId);
            Map<String, Object> result = future.get(5, java.util.concurrent.TimeUnit.SECONDS);
            assertEquals("CANCELED", result.get("status"), "sleep must stop at safe point, got " + result);
            Map<String, Object> exec = jobService.execution(execId);
            assertEquals(5, ((Number) exec.get("status")).intValue(), "CANCELED(5)");
            assertTrue(String.valueOf(exec.get("error_msg")).contains("canceled"));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void workerSleepHandlerHonorsTimeout() {
        jobService.createJob("worker-timeout-job", "timeout", "SLEEP", "{\"ms\":5000}", "CRON", "", 1, 1, 3);
        triggerOne("worker-timeout-job", LocalDateTime.of(2026, 12, 24, 10, 3, 0));
        Map<String, Object> result = workerExecutor.executeOne("worker-2", "worker-timeout-job");
        assertEquals("TIMEOUT", result.get("status"), "must stop at deadline, got " + result);
        Map<String, Object> exec = jobService.execution(String.valueOf(result.get("execId")));
        // 超时：report(FAILED) + cancel_requested=1
        assertEquals(3, ((Number) exec.get("status")).intValue(), "FAILED(3)");
    }

    @Test
    void workerReturnsNullWhenNoTask() {
        assertNull(workerExecutor.executeOne("worker-idle", "no-such-job"));
    }

    private void triggerOne(String jobKey, LocalDateTime planned) {
        Map<String, Object> result = jobService.trigger(jobKey, planned, 0, "leader");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> executions = (List<Map<String, Object>>) result.get("executions");
        assertFalse(executions.isEmpty());
    }
}
