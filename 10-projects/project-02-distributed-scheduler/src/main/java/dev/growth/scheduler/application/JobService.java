package dev.growth.scheduler.application;

import dev.growth.scheduler.common.BizException;
import dev.growth.scheduler.coordination.FenceStore;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class JobService {
    public static final int STATUS_WAITING = 0;
    public static final int STATUS_RUNNING = 1;
    public static final int STATUS_SUCCESS = 2;
    public static final int STATUS_FAILED = 3;
    public static final int STATUS_TIMEOUT = 4;

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final JobRepository repository;
    private final FenceStore fenceStore;

    public JobService(JobRepository repository, FenceStore fenceStore) {
        this.repository = repository;
        this.fenceStore = fenceStore;
    }

    @Transactional
    public void createJob(String jobKey, String name, String handlerType, String handlerParam,
                          String scheduleType, String cronExpr, int shardTotal, int timeoutSec, int retryMax) {
        if (jobKey == null || jobKey.isBlank()) {
            throw new BizException("1001", "jobKey required");
        }
        if (repository.findJob(jobKey) != null) {
            throw new BizException("3001", "任务已存在");
        }
        repository.insertJob(jobKey, name == null ? jobKey : name, handlerType == null ? "SHELL" : handlerType,
                handlerParam == null ? "{}" : handlerParam, scheduleType == null ? "CRON" : scheduleType,
                cronExpr == null ? "" : cronExpr, Math.max(shardTotal, 1), Math.max(timeoutSec, 1), Math.max(retryMax, 0));
    }

    public void pauseJob(String jobKey) {
        if (repository.findJob(jobKey) == null) {
            throw new BizException("2001", "任务不存在");
        }
        repository.pause(jobKey);
    }

    public List<Map<String, Object>> listJobs() {
        return repository.listJobs();
    }

    /**
     * 触发任务（同一计划时间 + 分片只生成一次执行记录；重复触发返回已存在 execId）。
     */
    @Transactional
    public Map<String, Object> trigger(String jobKey, LocalDateTime plannedFireTime, long fenceToken, String nodeId) {
        Map<String, Object> job = repository.findJob(jobKey);
        if (job == null) {
            throw new BizException("2001", "任务不存在");
        }
        if (((Number) job.get("status")).intValue() != 1) {
            throw new BizException("2002", "任务已暂停");
        }
        // 旧任期 Leader（fenceToken 不是存储中的当前值）拒绝写入
        if (fenceToken > 0 && !fenceStore.acquire("trigger:" + jobKey, fenceToken, nodeId)) {
            throw new BizException("4001", "租约失效或旧 fence_token 被拒绝");
        }
        long jobId = ((Number) job.get("id")).longValue();
        int shardTotal = ((Number) job.get("shard_total")).intValue();
        List<Map<String, Object>> created = new java.util.ArrayList<>();
        for (int shard = 0; shard < shardTotal; shard++) {
            String execId = execId(jobKey, plannedFireTime, shard);
            boolean inserted = repository.insertExecutionIfAbsent(execId, jobId, jobKey, shard, plannedFireTime);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("execId", execId);
            out.put("shardIndex", shard);
            out.put("created", inserted);
            created.add(out);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("jobKey", jobKey);
        result.put("executions", created);
        return result;
    }

    public static String execId(String jobKey, LocalDateTime plannedFireTime, int shardIndex) {
        return jobKey + "-" + plannedFireTime.format(TS) + "-" + shardIndex;
    }

    /** Worker 领取任务执行租约（WAITING→RUNNING）。 */
    @Transactional
    public boolean claim(String execId, String workerId) {
        if (repository.findExecution(execId) == null) {
            throw new BizException("2001", "执行记录不存在");
        }
        return repository.claim(execId, workerId);
    }

    /** Worker 回报结果（RUNNING→SUCCESS/FAILED）；重复回报返回 false（幂等）。 */
    @Transactional
    public boolean report(String execId, int status, String errorMsg) {
        return report(execId, status, errorMsg, null);
    }

    /**
     * Worker 回报结果并校验归属：传入 workerId 时，只接受当前持有该执行的 Worker；
     * 重派后旧 Worker 的迟到回报会被拒绝（返回 false）。
     */
    @Transactional
    public boolean report(String execId, int status, String errorMsg, String workerId) {
        if (status != STATUS_SUCCESS && status != STATUS_FAILED) {
            throw new BizException("1001", "非法终态状态");
        }
        return repository.finish(execId, status, errorMsg, workerId);
    }

    /** 超时回收：把 RUNNING 且 start_time 早于 now-timeout 的执行标记为 TIMEOUT。 */
    @Transactional
    public int reclaimTimeouts(String jobKey, int timeoutSec, LocalDateTime now) {
        Map<String, Object> job = repository.findJob(jobKey);
        if (job == null) {
            throw new BizException("2001", "任务不存在");
        }
        long jobId = ((Number) job.get("id")).longValue();
        int reclaimed = 0;
        for (Map<String, Object> exec : repository.listExecutions(jobKey)) {
            if (((Number) exec.get("status")).intValue() == STATUS_RUNNING) {
                String execId = String.valueOf(exec.get("exec_id"));
                int rows = repository.markTimedOut(execId, now.minusSeconds(timeoutSec));
                reclaimed += rows;
            }
        }
        return reclaimed;
    }

    public Map<String, Object> execution(String execId) {
        Map<String, Object> exec = repository.findExecution(execId);
        if (exec == null) {
            throw new BizException("2001", "执行记录不存在");
        }
        return exec;
    }

    public List<Map<String, Object>> executions(String jobKey) {
        return repository.listExecutions(jobKey);
    }

    public void heartbeat(String workerId, String address, int capacity) {
        if (workerId == null || workerId.isBlank()) {
            throw new BizException("1001", "workerId required");
        }
        repository.upsertWorkerHeartbeat(workerId, address == null ? "" : address, Math.max(capacity, 1));
    }

    public int markOfflineWorkers(LocalDateTime before) {
        return repository.markOfflineWorkers(before);
    }

    public List<Map<String, Object>> onlineWorkers() {
        return repository.onlineWorkers();
    }

    /** Worker 拉取并领取下一条 WAITING 执行记录；无任务返回 null。 */
    @Transactional
    public Map<String, Object> pullTask(String workerId, String jobKey) {
        if (workerId == null || workerId.isBlank()) {
            throw new BizException("1001", "workerId required");
        }
        return repository.claimNextWaiting(workerId, jobKey);
    }

    public long jobId(String jobKey) {
        Map<String, Object> job = repository.findJob(jobKey);
        return job == null ? -1 : ((Number) job.get("id")).longValue();
    }

    public Map<String, Object> findJobRaw(String jobKey) {
        return repository.findJob(jobKey);
    }
}