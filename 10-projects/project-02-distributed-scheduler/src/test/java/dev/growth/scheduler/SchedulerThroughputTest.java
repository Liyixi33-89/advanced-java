package dev.growth.scheduler;

import dev.growth.scheduler.application.CronScheduler;
import dev.growth.scheduler.application.JobService;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * S-P3 触发吞吐与精度压测（真实 MySQL + etcd；进程内微基准，不是生产容量结论）：
 * - 200 个任务 × 1 分片：Cron 一轮扫描的触发吞吐与耗时；
 * - 触发精度：计划时间与执行记录 planned_fire_time 精确到秒；
 * - 重复扫描幂等：不会重复生成执行。
 */
@SpringBootTest
@ActiveProfiles("test")
class SchedulerThroughputTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private JobService jobService;
    @Autowired private CronScheduler cronScheduler;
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
    void cronTickTriggersManyJobsWithinTimeBudget() {
        int jobs = 200;
        for (int i = 0; i < jobs; i++) {
            jobService.createJob("tp-cron-" + i, "tp", "LOG", "{}", "CRON", "0 * * * * ?", 1, 60, 3);
        }
        long token = elector.campaign(leaseKeeper.nodeId());
        assertTrue(token > 0);
        leaseKeeper.tick();

        LocalDateTime planned = LocalDateTime.of(2026, 12, 24, 12, 0, 0);
        long begin = System.currentTimeMillis();
        Map<String, Object> result = cronScheduler.tick(planned);
        long costMs = System.currentTimeMillis() - begin;
        @SuppressWarnings("unchecked")
        List<String> triggered = (List<String>) result.get("triggered");
        assertEquals(jobs, triggered.size(), "all due jobs triggered");
        assertEquals(jobs, metrics.count("cron.triggered"));
        Integer execCount = jdbc.queryForObject("SELECT COUNT(*) FROM job_execution", Integer.class);
        assertEquals(jobs, execCount, "one execution per job (1 shard)");
        // 精度：planned_fire_time 精确到秒（JDBC Timestamp 写入/读出同一时区转换环，避免 JVM/DB 时区差异）
        java.sql.Timestamp plannedAt = jdbc.queryForObject(
                "SELECT planned_fire_time FROM job_execution LIMIT 1", java.sql.Timestamp.class);
        assertEquals(java.sql.Timestamp.valueOf(planned), plannedAt, "planned fire time is second-exact");

        System.out.println("THROUGHPUT cronJobs=" + jobs + " triggered=" + triggered.size()
                + " costMs=" + costMs + " execCount=" + execCount);
        assertTrue(costMs < 20_000, "200 jobs trigger within 20s, costMs=" + costMs);

        // 同分钟再扫：幂等，不再触发
        Map<String, Object> again = cronScheduler.tick(planned.plusSeconds(10));
        @SuppressWarnings("unchecked")
        List<String> triggeredAgain = (List<String>) again.get("triggered");
        assertTrue(triggeredAgain.isEmpty(), "same minute re-scan must not re-trigger");
        assertEquals(jobs, jdbc.queryForObject("SELECT COUNT(*) FROM job_execution", Integer.class));
    }

    @Test
    void concurrentTriggerOfSameJobIsIdempotent() throws Exception {
        jobService.createJob("tp-concurrent", "tp-concurrent", "LOG", "{}", "CRON", "", 4, 60, 3);
        LocalDateTime planned = LocalDateTime.of(2026, 12, 24, 12, 10, 0);
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        for (int i = 0; i < threads; i++) {
            pool.submit(() -> {
                try {
                    start.await();
                    jobService.trigger("tp-concurrent", planned, 0, "leader");
                } catch (Exception ignored) {
                    // 并发下唯一键冲突被忽略（幂等）
                } finally {
                    done.countDown();
                }
            });
        }
        start.countDown();
        assertTrue(done.await(15, TimeUnit.SECONDS));
        pool.shutdownNow();
        // 4 分片 → 只有 4 条执行记录（唯一键去重）
        Integer execCount = jdbc.queryForObject("SELECT COUNT(*) FROM job_execution", Integer.class);
        assertEquals(4, execCount, "concurrent trigger deduped by unique key");
    }
}