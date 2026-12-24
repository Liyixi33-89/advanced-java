package dev.growth.scheduler.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * S-P3 Worker 执行循环（最小但真实执行）：
 * - 拉取 WAITING 执行（{@link JobService#pullTask}），按 handler_type 执行；
 * - 执行过程中在「安全停止点」检查 {@link CooperativeCancelService#shouldStop}——支持协作式中断；
 * - 成功 → report(SUCCESS, workerId)（带持有者校验）；失败 → report(FAILED, workerId) + 入重试队列；
 * - 超过 timeout_sec 仍未完成 → 请求取消（cancel_requested=1）并按超时收敛；
 * - 重派后旧 Worker 的回报会被 workerId 校验拒绝（AttemptFencingTest 覆盖）。
 *
 * 目前实现的 handler：LOG（记录参数并完成）、FAIL（总是失败，用于验证重试/死信）、
 * SLEEP（按 handler_param 里的 ms 睡眠，期间检查取消/超时，用于验证协作中断）。
 * 真实业务 job handler 可通过 {@link #registerHandler} 扩展。
 */
@Service
public class WorkerExecutor {
    private static final Logger log = LoggerFactory.getLogger(WorkerExecutor.class);
    private static final String HANDLER_LOG = "LOG";
    private static final String HANDLER_FAIL = "FAIL";
    private static final String HANDLER_SLEEP = "SLEEP";

    private final JdbcTemplate jdbc;
    private final JobService jobService;
    private final CooperativeCancelService cancelService;
    private final RetryService retryService;
    private final dev.growth.scheduler.common.SchedulerMetrics metrics;
    private final int pollIntervalMs;
    private volatile boolean running;

    public WorkerExecutor(JdbcTemplate jdbc, JobService jobService, CooperativeCancelService cancelService,
                          RetryService retryService, dev.growth.scheduler.common.SchedulerMetrics metrics) {
        this.jdbc = jdbc;
        this.jobService = jobService;
        this.cancelService = cancelService;
        this.retryService = retryService;
        this.metrics = metrics;
        this.pollIntervalMs = 100;
    }

    public void start() {
        running = true;
    }

    public void stop() {
        running = false;
    }

    public boolean isRunning() {
        return running;
    }

    /**
     * 执行一轮：拉取一条 WAITING 执行并执行完（成功/失败/超时/取消）。
     * 返回 null 表示没有可执行任务。
     */
    public Map<String, Object> executeOne(String workerId, String jobKey) {
        Map<String, Object> task = jobService.pullTask(workerId, jobKey);
        if (task == null) {
            metrics.inc("worker.pull_empty");
            return null;
        }
        return execute(workerId, task);
    }

    /** 执行已领取的任务（供测试与轮询循环复用）。 */
    public Map<String, Object> execute(String workerId, Map<String, Object> task) {
        metrics.inc("worker.executed");
        String execId = String.valueOf(task.get("exec_id"));
        String key = String.valueOf(task.get("job_key"));
        Map<String, Object> job = jobService.findJobRaw(key);
        String handlerType = job == null ? HANDLER_LOG : String.valueOf(job.get("handler_type"));
        String handlerParam = job == null ? "{}" : String.valueOf(job.get("handler_param"));
        int timeoutSec = job == null ? 60 : ((Number) job.get("timeout_sec")).intValue();
        int retryMax = job == null ? 0 : ((Number) job.get("retry_max")).intValue();

        long startNanos = System.nanoTime();
        long deadlineNanos = startNanos + timeoutSec * 1_000_000_000L;
        String outcome;
        try {
            outcome = runHandler(execId, handlerType, handlerParam, deadlineNanos);
        } catch (Exception e) {
            outcome = "FAIL:" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
        long costMs = (System.nanoTime() - startNanos) / 1_000_000;

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("execId", execId);
        if (outcome.startsWith("CANCELED")) {
            boolean acked = cancelService.acknowledgeCancel(execId, workerId);
            result.put("status", acked ? "CANCELED" : "ACK_REJECTED");
        } else if (outcome.startsWith("TIMEOUT")) {
            cancelService.requestCancel(execId);
            boolean reported = jobService.report(execId, JobService.STATUS_FAILED, "timeout", workerId);
            if (reported) {
                retryService.enqueueRetry(execId, currentRetryCount(execId), retryMax, "timeout");
            }
            result.put("status", reported ? "TIMEOUT" : "REPORT_REJECTED");
        } else if (outcome.startsWith("FAIL")) {
            boolean reported = jobService.report(execId, JobService.STATUS_FAILED, outcome, workerId);
            if (reported) {
                retryService.enqueueRetry(execId, currentRetryCount(execId), retryMax, outcome);
            }
            result.put("status", reported ? "FAILED" : "REPORT_REJECTED");
        } else {
            boolean reported = jobService.report(execId, JobService.STATUS_SUCCESS, "", workerId);
            if (reported) {
                retryService.completeRetries(execId);
            }
            result.put("status", reported ? "SUCCESS" : "REPORT_REJECTED");
        }
        result.put("costMs", costMs);
        result.put("outcome", outcome);
        String status = String.valueOf(result.get("status"));
        switch (status) {
            case "SUCCESS" -> metrics.inc("worker.success");
            case "FAILED", "TIMEOUT" -> metrics.inc("worker.failed");
            case "CANCELED" -> metrics.inc("worker.canceled");
            case "REPORT_REJECTED", "ACK_REJECTED" -> metrics.inc("worker.report_rejected");
            default -> { }
        }
        return result;
    }

    /**
     * 执行 handler，返回结果标记：
     * SUCCESS / FAIL:msg / CANCELED（安全停止点检测到取消） / TIMEOUT（超过 deadline）。
     */
    private String runHandler(String execId, String handlerType, String handlerParam, long deadlineNanos) {
        switch (handlerType == null ? HANDLER_LOG : handlerType.toUpperCase()) {
            case HANDLER_FAIL:
                return "FAIL:handler-fail";
            case HANDLER_SLEEP:
                return sleepWithStopChecks(execId, parseSleepMs(handlerParam), deadlineNanos);
            case HANDLER_LOG:
            default:
                return "SUCCESS";
        }
    }

    /**
     * 可中断睡眠：每 50ms 在安全停止点检查取消与超时。
     * 这是「协作式中断」真正接入执行循环的地方——Worker 主动停止，而不是被强杀。
     */
    private String sleepWithStopChecks(String execId, long sleepMs, long deadlineNanos) {
        long end = System.nanoTime() + sleepMs * 1_000_000L;
        while (System.nanoTime() < end) {
            if (cancelService.shouldStop(execId)) {
                return "CANCELED:requested";
            }
            if (System.nanoTime() >= deadlineNanos) {
                return "TIMEOUT:deadline";
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return "CANCELED:interrupted";
            }
        }
        if (cancelService.shouldStop(execId)) {
            return "CANCELED:requested";
        }
        return "SUCCESS";
    }

    private int currentRetryCount(String execId) {
        Map<String, Object> exec = jobService.execution(execId);
        Object retry = exec.get("retry_count");
        return retry instanceof Number n ? n.intValue() : 0;
    }

    private static long parseSleepMs(String param) {
        if (param == null) {
            return 0;
        }
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("(\\d+)").matcher(param);
        return matcher.find() ? Math.min(Integer.parseInt(matcher.group(1)), 60_000) : 0;
    }

    public List<Map<String, Object>> recentExecutions(String jobKey) {
        return jdbc.queryForList("SELECT exec_id, status, worker_id, attempt, retry_count, error_msg " +
                "FROM job_execution WHERE job_key = ? ORDER BY id DESC LIMIT 20", jobKey);
    }
}