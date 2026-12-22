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

    public JobController(JobService jobService, EtcdLeaderElector elector) {
        this.jobService = jobService;
        this.elector = elector;
    }

    public record CreateJobRequest(String jobKey, String name, String handlerType, String handlerParam,
                                   String scheduleType, String cronExpr, Integer shardTotal,
                                   Integer timeoutSec, Integer retryMax) { }

    public record TriggerRequest(String jobKey, String plannedFireTime, Long fenceToken, String nodeId) { }

    public record HeartbeatRequest(String workerId, String address, Integer capacity) { }

    public record ClaimRequest(String execId, String workerId) { }

    public record ReportRequest(String execId, Integer status, String errorMsg) { }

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
                request.errorMsg() == null ? "" : request.errorMsg());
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
}