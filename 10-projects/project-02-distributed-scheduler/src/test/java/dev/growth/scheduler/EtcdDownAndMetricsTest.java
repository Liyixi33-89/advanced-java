package dev.growth.scheduler;

import dev.growth.scheduler.application.CronScheduler;
import dev.growth.scheduler.application.JobService;
import dev.growth.scheduler.application.WorkerExecutor;
import dev.growth.scheduler.common.SchedulerMetrics;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * S-P3 etcd 不可用停调度 + 调度可观测性指标：
 * - Leader 租约续期成功计 keepalive_ok；etcd 不可达时续约失败计 keepalive_failed；
 * - 租约失效（超 TTL 未续约）后 Cron 调度停止（notLeader=true，不产生执行）；
 * - 非 Leader 节点自动重新竞选（recampaign）；
 * - Cron/Worker 指标计数正确。
 */
@SpringBootTest
@ActiveProfiles("test")
class EtcdDownAndMetricsTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private JobService jobService;
    @Autowired private CronScheduler cronScheduler;
    @Autowired private WorkerExecutor workerExecutor;
    @Autowired private EtcdLeaderElector elector;
    @Autowired private LeaderLeaseKeeper leaseKeeper;
    @Autowired private SchedulerMetrics metrics;
    @Autowired private FenceStore fenceStore;

    @BeforeEach
    void clean() {
        for (String table : List.of("retry_queue", "job_execution", "job", "worker", "shard_assignment",
                "scheduler_node", "fence_state")) {
            jdbc.execute("DELETE FROM " + table);
        }
        fenceStore.clearAll();
        metrics.reset();
        elector.resign();
    }

    @Test
    void leaderKeepAliveCountsAndHoldsLease() {
        long token = elector.campaign(leaseKeeper.nodeId());
        assertTrue(token > 0, "campaign ok");
        assertTrue(leaseKeeper.holdsLease(), "fresh lease valid");
        assertTrue(leaseKeeper.tick(), "keepAlive ok");
        assertEquals(1, metrics.count("leader.keepalive_ok"));
        assertEquals(0, metrics.count("leader.keepalive_failed"));
    }

    @Test
    void lostLeaseStopsCronTriggering() {
        jobService.createJob("etcd-down-job", "etcd-down", "LOG", "{}", "CRON", "0 * * * * ?", 1, 60, 3);
        long token = elector.campaign(leaseKeeper.nodeId());
        assertTrue(token > 0);
        // 模拟「很久没续约」：租约超过 TTL → holdsLease 为 false
        leaseKeeper.forceLastKeepAliveForTest(System.currentTimeMillis() - 60_000);
        assertFalse(leaseKeeper.holdsLease(), "lease must be considered expired");

        Map<String, Object> result = cronScheduler.tick(LocalDateTime.of(2026, 12, 24, 11, 0, 0));
        assertEquals(true, result.get("notLeader"), "lease expired => stop scheduling");
        @SuppressWarnings("unchecked")
        List<String> triggered = (List<String>) result.get("triggered");
        assertTrue(triggered.isEmpty(), "no trigger when lease lost");
        Integer execCount = jdbc.queryForObject("SELECT COUNT(*) FROM job_execution", Integer.class);
        assertEquals(0, execCount, "no execution created while lease lost");
        assertEquals(1, metrics.count("cron.not_leader"));
    }

    @Test
    void renewLeaseRestoresScheduling() {
        jobService.createJob("etcd-back-job", "etcd-back", "LOG", "{}", "CRON", "0 * * * * ?", 1, 60, 3);
        long token = elector.campaign(leaseKeeper.nodeId());
        assertTrue(token > 0);
        leaseKeeper.tick(); // 正常续约
        Map<String, Object> result = cronScheduler.tick(LocalDateTime.of(2026, 12, 24, 11, 1, 0));
        assertEquals(false, result.get("notLeader"), "lease valid => leader");
        @SuppressWarnings("unchecked")
        List<String> triggered = (List<String>) result.get("triggered");
        assertTrue(triggered.contains("etcd-back-job@2026-12-24T11:01"), "triggered after lease renew");
    }

    @Test
    void nonLeaderAutoCampaignsWhenSlotFree() {
        boolean leader = leaseKeeper.tick();
        assertTrue(leader, "auto campaign should win when slot free");
        assertEquals(1, metrics.count("leader.recampaign"));
    }

    @Test
    void workerMetricsCountedByOutcome() {
        jobService.createJob("metrics-worker-job", "metrics", "LOG", "{}", "CRON", "", 1, 60, 3);
        jobService.createJob("metrics-fail-job", "metrics-fail", "FAIL", "{}", "CRON", "", 1, 60, 2);
        triggerOne("metrics-worker-job", LocalDateTime.of(2026, 12, 24, 11, 10, 0));
        triggerOne("metrics-fail-job", LocalDateTime.of(2026, 12, 24, 11, 11, 0));

        assertEquals("SUCCESS", workerExecutor.executeOne("worker-m", "metrics-worker-job").get("status"));
        assertEquals("FAILED", workerExecutor.executeOne("worker-m", "metrics-fail-job").get("status"));
        assertEquals(2, metrics.count("worker.executed"));
        assertEquals(1, metrics.count("worker.success"));
        assertEquals(1, metrics.count("worker.failed"));
        // 空拉取
        assertEquals(null, workerExecutor.executeOne("worker-m", "metrics-worker-job"));
        assertEquals(1, metrics.count("worker.pull_empty"));
    }

    @Test
    void cronMetricsCountTriggeredAndSkipped() {
        jobService.createJob("metrics-cron-job", "metrics-cron", "LOG", "{}", "CRON", "0 * * * * ?", 1, 60, 3);
        elector.resign();
        long token = elector.campaign(leaseKeeper.nodeId());
        assertTrue(token > 0);
        leaseKeeper.tick();
        cronScheduler.tick(LocalDateTime.of(2026, 12, 24, 11, 20, 0));
        cronScheduler.tick(LocalDateTime.of(2026, 12, 24, 11, 20, 10)); // 同分钟：跳过
        assertEquals(1, metrics.count("cron.triggered"));
        assertTrue(metrics.count("cron.skipped") >= 1, "same-minute scan skipped");
        assertEquals(2, metrics.count("cron.tick"));
    }

    private void triggerOne(String jobKey, LocalDateTime planned) {
        jobService.trigger(jobKey, planned, 0, "leader");
    }
}