package dev.growth.scheduler.application;

import dev.growth.scheduler.coordination.EtcdLeaderElector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * S-P3 调度循环定时驱动（默认关闭，scheduler.loop.enabled=true 开启）：
 * - leader：当前节点是 Leader 时，按 cron 扫描并触发到期任务（{@link CronScheduler}）；
 * - worker：每个节点定时拉取并执行 WAITING 执行（{@link WorkerExecutor}）。
 * 拆开关是为了让测试可显式驱动 tick/executeOne，而不依赖真实时间。
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "scheduler.loop.enabled", havingValue = "true")
public class SchedulerLoopJob {
    private static final Logger log = LoggerFactory.getLogger(SchedulerLoopJob.class);

    private final CronScheduler cronScheduler;
    private final WorkerExecutor workerExecutor;
    private final EtcdLeaderElector elector;
    private final dev.growth.scheduler.coordination.LeaderLeaseKeeper leaseKeeper;
    private final String workerId;

    public SchedulerLoopJob(CronScheduler cronScheduler, WorkerExecutor workerExecutor,
                            EtcdLeaderElector elector,
                            dev.growth.scheduler.coordination.LeaderLeaseKeeper leaseKeeper,
                            @Value("${scheduler.loop.worker-id:}") String workerId) {
        this.cronScheduler = cronScheduler;
        this.workerExecutor = workerExecutor;
        this.elector = elector;
        this.leaseKeeper = leaseKeeper;
        this.workerId = workerId == null || workerId.isBlank()
                ? "worker-" + java.util.UUID.randomUUID().toString().substring(0, 8) : workerId;
    }

    /** Leader 租约续期 + 失效重选：etcd 不可用导致续约失败后自动停调度。 */
    @Scheduled(fixedDelayString = "${scheduler.loop.lease-interval-ms:2000}")
    public void leaseTick() {
        try {
            leaseKeeper.tick();
        } catch (RuntimeException e) {
            log.warn("lease tick failed: {}", e.getMessage());
        }
    }

    /** Leader 调度循环：只有 Leader 节点才触发 cron。 */
    @Scheduled(fixedDelayString = "${scheduler.loop.cron-interval-ms:1000}")
    public void cronTick() {
        try {
            Map<String, Object> result = cronScheduler.tick(LocalDateTime.now());
            Object triggered = result.get("triggered");
            if (triggered instanceof java.util.List<?> list && !list.isEmpty()) {
                log.info("cron triggered: {}", list);
            }
        } catch (RuntimeException e) {
            log.warn("cron tick failed: {}", e.getMessage());
        }
    }

    /** Worker 执行循环：拉取一条 WAITING 并执行。 */
    @Scheduled(fixedDelayString = "${scheduler.loop.worker-interval-ms:200}")
    public void workerTick() {
        if (!workerExecutor.isRunning()) {
            return;
        }
        try {
            workerExecutor.executeOne(workerId, null);
        } catch (RuntimeException e) {
            log.warn("worker execute failed: {}", e.getMessage());
        }
    }

    public String workerId() {
        return workerId;
    }
}