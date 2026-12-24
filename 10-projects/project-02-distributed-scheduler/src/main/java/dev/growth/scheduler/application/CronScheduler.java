package dev.growth.scheduler.application;

import dev.growth.scheduler.coordination.EtcdLeaderElector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * S-P3 Cron 触发调度循环（由 Leader 驱动）：
 * - 遍历 status=1（运行中）且 schedule_type=CRON 的任务，按 cron_expr 计算「上一个计划时间」；
 * - 若该计划时间尚未生成执行记录，则调用 {@link JobService#trigger}（幂等：唯一键防重复）；
 * - 只有当前 Leader（fenceToken 有效）才触发，旧任期 Leader 的触发被 FenceStore 拒绝；
 * - 支持补触发窗口：只补最近 misfireWindowSeconds 内的计划时间，避免停机后一次性补发大量执行。
 */
@Service
public class CronScheduler {
    private static final Logger log = LoggerFactory.getLogger(CronScheduler.class);
    private static final int MAX_MISFIRE_WINDOW_SECONDS = 3600;

    private final JdbcTemplate jdbc;
    private final JobService jobService;
    private final EtcdLeaderElector elector;
    private final dev.growth.scheduler.coordination.LeaderLeaseKeeper leaseKeeper;
    private final dev.growth.scheduler.common.SchedulerMetrics metrics;
    private final int misfireWindowSeconds;

    public CronScheduler(JdbcTemplate jdbc, JobService jobService, EtcdLeaderElector elector,
                         dev.growth.scheduler.coordination.LeaderLeaseKeeper leaseKeeper,
                         dev.growth.scheduler.common.SchedulerMetrics metrics,
                         @org.springframework.beans.factory.annotation.Value(
                                 "${scheduler.cron.misfire-window-seconds:60}") int misfireWindowSeconds) {
        this.jdbc = jdbc;
        this.jobService = jobService;
        this.elector = elector;
        this.leaseKeeper = leaseKeeper;
        this.metrics = metrics;
        this.misfireWindowSeconds = Math.max(0, Math.min(misfireWindowSeconds, MAX_MISFIRE_WINDOW_SECONDS));
    }

    /**
     * 执行一轮 Cron 调度扫描（now 由调用方注入，便于测试）。
     * 返回本轮触发结果：{triggered: [jobKey@plannedFireTime], skipped: n, notLeader: bool}。
     */
    public Map<String, Object> tick(LocalDateTime now) {
        Map<String, Object> out = new LinkedHashMap<>();
        metrics.inc("cron.tick");
        // 租约必须仍有效（etcd 不可用导致续约失败后，不再触发新的调度）
        if (!elector.isLeader(elector.nodeId()) || elector.fenceToken() <= 0 || !leaseKeeper.holdsLease()) {
            metrics.inc("cron.not_leader");
            out.put("notLeader", true);
            out.put("triggered", List.of());
            return out;
        }
        long fenceToken = elector.fenceToken();
        String nodeId = elector.nodeId();
        LocalDateTime windowStart = now.minusSeconds(misfireWindowSeconds);
        List<Map<String, Object>> jobs = jdbc.queryForList(
                "SELECT job_key, cron_expr FROM job WHERE status = 1 AND schedule_type = 'CRON' " +
                        "AND cron_expr <> '' ORDER BY id");
        List<String> triggered = new java.util.ArrayList<>();
        int skipped = 0;
        for (Map<String, Object> job : jobs) {
            String jobKey = String.valueOf(job.get("job_key"));
            String expr = String.valueOf(job.get("cron_expr"));
            LocalDateTime planned;
            try {
                planned = lastFireTime(expr, now);
            } catch (RuntimeException e) {
                log.warn("skip job {} with invalid cron '{}': {}", jobKey, expr, e.getMessage());
                skipped++;
                continue;
            }
            if (planned == null || planned.isBefore(windowStart)) {
                skipped++;
                continue;
            }
            if (alreadyTriggered(jobKey, planned)) {
                skipped++;
                continue;
            }
            try {
                jobService.trigger(jobKey, planned, fenceToken, nodeId);
                triggered.add(jobKey + "@" + planned);
            } catch (RuntimeException e) {
                // 旧任期被 FenceStore 拒绝（4001）或任务暂停：本轮跳过
                log.debug("trigger rejected for {}: {}", jobKey, e.getMessage());
                skipped++;
            }
        }
        out.put("notLeader", false);
        out.put("triggered", triggered);
        out.put("skipped", skipped);
        metrics.add("cron.triggered", triggered.size());
        metrics.add("cron.skipped", skipped);
        return out;
    }

    /** 计算 now 之前（含 now）最近一次计划触发时间。 */
    static LocalDateTime lastFireTime(String cronExpr, LocalDateTime now) {
        CronExpression cron = CronExpression.parse(cronExpr);
        LocalDateTime candidate = now.withNano(0);
        LocalDateTime lowerBound = now.minusDays(2);
        while (!candidate.isBefore(lowerBound)) {
            if (cron.matches(candidate)) {
                return candidate;
            }
            candidate = candidate.minusSeconds(1);
        }
        return null;
    }

    private boolean alreadyTriggered(String jobKey, LocalDateTime planned) {
        String execId = JobService.execId(jobKey, planned, 0);
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM job_execution WHERE exec_id = ?",
                Integer.class, execId);
        return count != null && count > 0;
    }

    public int misfireWindowSeconds() {
        return misfireWindowSeconds;
    }
}