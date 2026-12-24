package dev.growth.scheduler.application;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Repository
public class JobRepository {
    private final JdbcTemplate jdbc;

    public JobRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insertJob(String jobKey, String name, String handlerType, String handlerParam,
                          String scheduleType, String cronExpr, int shardTotal, int timeoutSec, int retryMax) {
        jdbc.update("INSERT INTO job(job_key, name, handler_type, handler_param, schedule_type, cron_expr, " +
                        "shard_total, timeout_sec, retry_max, status) VALUES (?,?,?,?,?,?,?,?,?,1)",
                jobKey, name, handlerType, handlerParam, scheduleType, cronExpr, shardTotal, timeoutSec, retryMax);
    }

    public Map<String, Object> findJob(String jobKey) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, job_key, name, handler_type, handler_param, shard_total, schedule_type, status, " +
                        "retry_max, timeout_sec FROM job WHERE job_key = ?", jobKey);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public void pause(String jobKey) {
        jdbc.update("UPDATE job SET status = 0 WHERE job_key = ?", jobKey);
    }

    public List<Map<String, Object>> listJobs() {
        return jdbc.queryForList("SELECT job_key, name, status, shard_total FROM job ORDER BY id");
    }

    /** 插入执行记录：唯一键 (job_id, planned_fire_time, shard_index) 防重复执行。 */
    public boolean insertExecutionIfAbsent(String execId, long jobId, String jobKey, int shardIndex,
                                           LocalDateTime plannedFireTime) {
        int rows = jdbc.update("INSERT IGNORE INTO job_execution(exec_id, job_id, job_key, shard_index, " +
                        "planned_fire_time, status, retry_count) VALUES (?,?,?,?,?,0,0)",
                execId, jobId, jobKey, shardIndex, Timestamp.valueOf(plannedFireTime));
        return rows == 1;
    }

    public Map<String, Object> findExecution(String execId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT exec_id, job_id, job_key, shard_index, planned_fire_time, worker_id, status, retry_count, " +
                        "attempt, cancel_requested, start_time, end_time, error_msg FROM job_execution WHERE exec_id = ?", execId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** 领取执行租约：仅 WAITING(0) 可被领取；每次领取 attempt+1；返回是否成功。 */
    public boolean claim(String execId, String workerId) {
        int rows = jdbc.update("UPDATE job_execution SET status = 1, worker_id = ?, attempt = attempt + 1, " +
                "start_time = NOW(3) WHERE exec_id = ? AND status = 0", workerId, execId);
        return rows == 1;
    }

    /**
     * 报告结果：仅 RUNNING(1) 且 worker_id 匹配可收敛；重复回报被拒绝（幂等）。
     * workerId 为空时不做归属校验（兼容旧调用）；传了 workerId 则要求是当前持有者。
     */
    public boolean finish(String execId, int status, String errorMsg, String workerId) {
        if (workerId == null || workerId.isBlank()) {
            int rows = jdbc.update("UPDATE job_execution SET status = ?, end_time = NOW(3), error_msg = ? " +
                    "WHERE exec_id = ? AND status = 1", status, errorMsg == null ? "" : errorMsg, execId);
            return rows == 1;
        }
        int rows = jdbc.update("UPDATE job_execution SET status = ?, end_time = NOW(3), error_msg = ? " +
                "WHERE exec_id = ? AND status = 1 AND worker_id = ?", status, errorMsg == null ? "" : errorMsg,
                execId, workerId);
        return rows == 1;
    }

    /** 重派/重试把执行放回 WAITING：清空 worker_id 与 attempt（下次 claim 重新计数）。 */
    public int releaseToWaiting(String execId) {
        return jdbc.update("UPDATE job_execution SET status = 0, worker_id = '', attempt = 0, " +
                "start_time = NULL, end_time = NULL WHERE exec_id = ? AND status IN (0,1,3,4)", execId);
    }

    public int markTimedOut(String execId, LocalDateTime timeoutBefore) {
        return jdbc.update("UPDATE job_execution SET status = 4, end_time = NOW(3), error_msg = 'timeout' " +
                "WHERE exec_id = ? AND status = 1 AND start_time < ?", execId, Timestamp.valueOf(timeoutBefore));
    }

    public List<Map<String, Object>> listExecutions(String jobKey) {
        return jdbc.queryForList("SELECT exec_id, job_key, shard_index, status, worker_id, retry_count, error_msg " +
                "FROM job_execution WHERE job_key = ? ORDER BY id", jobKey);
    }

    public void upsertWorkerHeartbeat(String workerId, String address, int capacity) {
        jdbc.update("INSERT INTO worker(worker_id, address, status, last_heartbeat, capacity) " +
                        "VALUES (?,?,1,NOW(3),?) ON DUPLICATE KEY UPDATE address=VALUES(address), status=1, " +
                        "last_heartbeat=NOW(3), capacity=VALUES(capacity)",
                workerId, address, capacity);
    }

    public int markOfflineWorkers(LocalDateTime before) {
        return jdbc.update("UPDATE worker SET status = 0 WHERE status = 1 AND last_heartbeat < ?",
                Timestamp.valueOf(before));
    }

    public List<Map<String, Object>> onlineWorkers() {
        return jdbc.queryForList("SELECT worker_id, address, capacity FROM worker WHERE status = 1");
    }

    /** Worker 拉取：领取最早的一条 WAITING 执行记录（按 jobKey 可选过滤）。 */
    public Map<String, Object> claimNextWaiting(String workerId, String jobKey) {
        List<Map<String, Object>> rows;
        if (jobKey == null || jobKey.isBlank()) {
            rows = jdbc.queryForList("SELECT exec_id FROM job_execution WHERE status = 0 ORDER BY id LIMIT 1");
        } else {
            rows = jdbc.queryForList("SELECT exec_id FROM job_execution WHERE status = 0 AND job_key = ? ORDER BY id LIMIT 1",
                    jobKey);
        }
        if (rows.isEmpty()) {
            return null;
        }
        String execId = String.valueOf(rows.get(0).get("exec_id"));
        int updated = jdbc.update("UPDATE job_execution SET status = 1, worker_id = ?, attempt = attempt + 1, " +
                "start_time = NOW(3) WHERE exec_id = ? AND status = 0", workerId, execId);
        if (updated != 1) {
            return null;
        }
        return findExecution(execId);
    }
}