package dev.growth.scheduler.interfaces;

import dev.growth.scheduler.application.JobService;
import dev.growth.scheduler.common.ApiResult;
import dev.growth.scheduler.coordination.EtcdLeaderElector;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class JobController {
    private static final DateTimeFormatter PLAN = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private final JobService jobService;
    private final EtcdLeaderElector elector;
    private final dev.growth.scheduler.application.ShardService shardService;
    private final dev.growth.scheduler.application.RetryService retryService;
    private final dev.growth.scheduler.application.CooperativeCancelService cooperativeCancelService;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final dev.growth.scheduler.common.SchedulerMetrics schedulerMetrics;

    public JobController(JobService jobService, EtcdLeaderElector elector,
                         dev.growth.scheduler.application.ShardService shardService,
                         dev.growth.scheduler.application.RetryService retryService,
                         dev.growth.scheduler.application.CooperativeCancelService cooperativeCancelService,
                         org.springframework.jdbc.core.JdbcTemplate jdbc,
                         dev.growth.scheduler.common.SchedulerMetrics schedulerMetrics) {
        this.jobService = jobService;
        this.elector = elector;
        this.shardService = shardService;
        this.retryService = retryService;
        this.cooperativeCancelService = cooperativeCancelService;
        this.jdbc = jdbc;
        this.schedulerMetrics = schedulerMetrics;
    }

    public record CreateJobRequest(String jobKey, String name, String handlerType, String handlerParam,
                                   String scheduleType, String cronExpr, Integer shardTotal,
                                   Integer timeoutSec, Integer retryMax) { }

    public record TriggerRequest(String jobKey, String plannedFireTime, Long fenceToken, String nodeId) { }

    public record HeartbeatRequest(String workerId, String address, Integer capacity) { }

    public record ClaimRequest(String execId, String workerId) { }

    public record ReportRequest(String execId, Integer status, String errorMsg, String workerId) { }

    public record CampaignRequest(String nodeId) { }

    @PostMapping("/jobs")
    public ApiResult<Map<String, Object>> create(@RequestBody CreateJobRequest request) {
        jobService.createJob(request.jobKey(), request.name(), request.handlerType(), request.handlerParam(),
                request.scheduleType(), request.cronExpr(),
                request.shardTotal() == null ? 1 : request.shardTotal(),
                request.timeoutSec() == null ? 300 : request.timeoutSec(),
                request.retryMax() == null ? 3 : request.retryMax());
        return ApiResult.ok(Map.of("jobKey", request.jobKey()));
    }

    @GetMapping("/jobs")
    public ApiResult<List<Map<String, Object>>> list() {
        return ApiResult.ok(jobService.listJobs());
    }

    @PostMapping("/jobs/{jobKey}/pause")
    public ApiResult<Map<String, Object>> pause(@PathVariable String jobKey) {
        jobService.pauseJob(jobKey);
        return ApiResult.ok(Map.of("jobKey", jobKey, "paused", true));
    }

    @PostMapping("/jobs/trigger")
    public ApiResult<Map<String, Object>> trigger(@RequestBody TriggerRequest request) {
        LocalDateTime planned = request.plannedFireTime() == null || request.plannedFireTime().isBlank()
                ? LocalDateTime.now().withNano(0)
                : LocalDateTime.parse(request.plannedFireTime(), PLAN);
        long token = request.fenceToken() == null ? 0 : request.fenceToken();
        return ApiResult.ok(jobService.trigger(request.jobKey(), planned, token, request.nodeId()));
    }

    @GetMapping("/jobs/{jobKey}/executions")
    public ApiResult<List<Map<String, Object>>> executions(@PathVariable String jobKey) {
        return ApiResult.ok(jobService.executions(jobKey));
    }

    @PostMapping("/internal/heartbeat")
    public ApiResult<Map<String, Object>> heartbeat(@RequestBody HeartbeatRequest request) {
        jobService.heartbeat(request.workerId(), request.address(), request.capacity() == null ? 16 : request.capacity());
        return ApiResult.ok(Map.of("workerId", request.workerId(), "status", "ONLINE"));
    }

    @PostMapping("/internal/claim")
    public ApiResult<Map<String, Object>> claim(@RequestBody ClaimRequest request) {
        boolean claimed = jobService.claim(request.execId(), request.workerId());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("execId", request.execId());
        out.put("claimed", claimed);
        return ApiResult.ok(out);
    }

    @PostMapping("/internal/report")
    public ApiResult<Map<String, Object>> report(@RequestBody ReportRequest request) {
        boolean accepted = jobService.report(request.execId(), request.status(),
                request.errorMsg() == null ? "" : request.errorMsg(), request.workerId());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("execId", request.execId());
        out.put("accepted", accepted);
        return ApiResult.ok(out);
    }

    @PostMapping("/internal/campaign")
    public ApiResult<Map<String, Object>> campaign(@RequestBody CampaignRequest request) {
        long token = elector.campaign(request.nodeId());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("nodeId", request.nodeId());
        out.put("leader", token > 0);
        out.put("fenceToken", token);
        return ApiResult.ok(out);
    }

    @GetMapping("/internal/leader")
    public ApiResult<Map<String, Object>> leader() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("leader", elector.currentLeader());
        out.put("fenceToken", elector.currentFenceToken());
        return ApiResult.ok(out);
    }

    public record PullRequest(String workerId, String jobKey) { }

    @PostMapping("/internal/pull")
    public ApiResult<Map<String, Object>> pull(@RequestBody PullRequest request) {
        Map<String, Object> task = jobService.pullTask(request.workerId(), request.jobKey());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("hasTask", task != null);
        out.put("execution", task);
        return ApiResult.ok(out);
    }

    @PostMapping("/jobs/{jobKey}/shards/assign")
    public ApiResult<Map<String, Object>> assignShards(@PathVariable String jobKey) {
        return ApiResult.ok(shardService.assign(jobKey));
    }

    @GetMapping("/jobs/{jobKey}/shards")
    public ApiResult<List<Map<String, Object>>> listShards(@PathVariable String jobKey) {
        return ApiResult.ok(shardService.list(jobKey));
    }

    public record ReclaimRequest(String jobKey, Integer timeoutSec, Integer maxRetries) { }

    @PostMapping("/internal/reclaim")
    public ApiResult<Map<String, Object>> reclaim(@RequestBody ReclaimRequest request) {
        Map<String, Object> job = jobService.findJobRaw(request.jobKey());
        int timeoutSec = request.timeoutSec() != null ? request.timeoutSec()
                : (job != null && job.get("timeout_sec") != null ? ((Number) job.get("timeout_sec")).intValue() : 300);
        int retryMax = request.maxRetries() != null ? request.maxRetries()
                : (job != null && job.get("retry_max") != null ? ((Number) job.get("retry_max")).intValue() : 3);
        int reclaimed = jobService.reclaimTimeouts(request.jobKey(), timeoutSec, java.time.LocalDateTime.now());
        int retried = 0;
        int dead = 0;
        for (Map<String, Object> exec : jobService.executions(request.jobKey())) {
            if (((Number) exec.get("status")).intValue() == JobService.STATUS_TIMEOUT) {
                String execId = String.valueOf(exec.get("exec_id"));
                int retryCount = ((Number) exec.get("retry_count")).intValue();
                boolean enqueued = retryService.enqueueRetry(execId, retryCount, retryMax, "timeout");
                if (enqueued) {
                    retried++;
                } else {
                    jdbc.update("UPDATE job_execution SET status = ? WHERE exec_id = ? AND status = 4",
                            JobService.STATUS_FAILED, execId);
                    dead++;
                }
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("reclaimed", reclaimed);
        out.put("retried", retried);
        out.put("deadLetters", dead);
        return ApiResult.ok(out);
    }

    @PostMapping("/internal/retries/claim")
    public ApiResult<Map<String, Object>> claimRetries() {
        int processed = retryService.claimDueRetries(java.time.LocalDateTime.now());
        return ApiResult.ok(Map.of("processed", processed));
    }

    @GetMapping("/jobs/{jobKey}/dead-letters")
    public ApiResult<List<Map<String, Object>>> deadLetters(@PathVariable String jobKey) {
        return ApiResult.ok(retryService.deadLetters(jobKey));
    }

    @PostMapping("/internal/workers/offline")
    public ApiResult<Map<String, Object>> offline(@RequestParam(defaultValue = "30") int heartbeatTimeoutSec) {
        return ApiResult.ok(retryService.reassignOffline(java.time.LocalDateTime.now().minusSeconds(heartbeatTimeoutSec)));
    }

    @PostMapping("/jobs/{jobKey}/shards/rebalance")
    public ApiResult<Map<String, Object>> rebalance(@PathVariable String jobKey) {
        return ApiResult.ok(shardService.rebalance(jobKey));
    }

    @PostMapping("/internal/cancel/{execId}")
    public ApiResult<Map<String, Object>> requestCancel(@PathVariable String execId) {
        int updated = cooperativeCancelService.requestCancel(execId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("execId", execId);
        out.put("cancelRequested", updated == 1);
        return ApiResult.ok(out);
    }

    @PostMapping("/internal/cancel/{execId}/ack")
    public ApiResult<Map<String, Object>> acknowledgeCancel(@PathVariable String execId,
                                                            @RequestParam String workerId) {
        boolean accepted = cooperativeCancelService.acknowledgeCancel(execId, workerId);
        return ApiResult.ok(Map.of("execId", execId, "canceled", accepted));
    }

    @GetMapping("/internal/cancel/{execId}")
    public ApiResult<Map<String, Object>> cancelStatus(@PathVariable String execId) {
        return ApiResult.ok(cooperativeCancelService.status(execId));
    }

    /** S-P3 观测接口：Cron/Worker/Leader 续约计数。 */
    @GetMapping("/metrics")
    public ApiResult<Map<String, Object>> metrics() {
        Map<String, Object> out = new LinkedHashMap<>(schedulerMetrics.snapshot());
        out.put("leader", elector.isLeader(elector.nodeId()));
        out.put("fenceToken", elector.fenceToken());
        return ApiResult.ok(out);
    }
}