package dev.growth.scheduler.application;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * S-P2 重试队列与死信：
 * - 执行失败/超时后入 retry_queue（唯一键 exec_id+retry_count 防重复入队）；
 * - 到期（retry_at <= now）的待重试记录可被领取并重新置回 WAITING 执行；
 * - 达到 retry_max 后不再重试，标记为 FAILED 死信（status=3 终态，可查询/人工处理）。
 */
@Service
public class RetryService {
    private final JdbcTemplate jdbc;
    private final JobRepository jobRepository;

    public RetryService(JdbcTemplate jdbc, JobRepository jobRepository) {
        this.jdbc = jdbc;
        this.jobRepository = jobRepository;
    }

    /** 失败/超时入重试队列；达到 retry_max 时不再入队并返回 false（死信）。 */
    @Transactional
    public boolean enqueueRetry(String execId, int retryCount, int retryMax, String reason) {
        if (retryCount >= retryMax) {
            return false;
        }
        LocalDateTime retryAt = LocalDateTime.now().plusSeconds((long) Math.pow(2, Math.min(retryCount, 8)));
        jdbc.update("INSERT IGNORE INTO retry_queue(exec_id, retry_at, retry_count, reason, status) " +
                "VALUES (?,?,?,?,0)", execId, Timestamp.valueOf(retryAt), retryCount, reason == null ? "" : reason);
        return true;
    }

    /** 领取到期重试：把执行记录置回 WAITING 并更新 retry_count；返回本轮处理数量。 */
    @Transactional
    public int claimDueRetries(LocalDateTime now) {
        List<Map<String, Object>> due = jdbc.queryForList(
                "SELECT id, exec_id, retry_count FROM retry_queue WHERE status = 0 AND retry_at <= ? ORDER BY id",
                Timestamp.valueOf(now));
        int processed = 0;
        for (Map<String, Object> row : due) {
            long id = ((Number) row.get("id")).longValue();
            String execId = String.valueOf(row.get("exec_id"));
            int retryCount = ((Number) row.get("retry_count")).intValue();
            int rows = jdbc.update("UPDATE retry_queue SET status = 1 WHERE id = ? AND status = 0", id);
            if (rows == 0) {
                continue;
            }
            jdbc.update("UPDATE job_execution SET status = 0, worker_id = '', attempt = 0, " +
                    "retry_count = retry_count + 1, cancel_requested = 0, " +
                    "start_time = NULL, end_time = NULL WHERE exec_id = ? AND status IN (3,4)", execId);
            processed++;
        }
        return processed;
    }

    /** 标记重试记录完成（执行成功后调用）。 */
    public void completeRetries(String execId) {
        jdbc.update("UPDATE retry_queue SET status = 2 WHERE exec_id = ? AND status IN (0,1)", execId);
    }

    public List<Map<String, Object>> listRetries(String execId) {
        return jdbc.queryForList("SELECT exec_id, retry_count, reason, status FROM retry_queue " +
                "WHERE exec_id = ? ORDER BY id", execId);
    }

    /** 死信：status=3 的执行记录。 */
    public List<Map<String, Object>> deadLetters(String jobKey) {
        return jdbc.queryForList("SELECT exec_id, job_key, status, retry_count, error_msg FROM job_execution " +
                "WHERE job_key = ? AND status = 3 ORDER BY id", jobKey);
    }

    /**
     * Worker 宕机重派：把分配到离线 Worker 的 WAITING/RUNNING 执行记录释放回 WAITING，
     * 并写入重试队列（由其他在线 Worker 重新领取）。
     */
    @Transactional
    public Map<String, Object> reassignOffline(LocalDateTime heartbeatBefore) {
        int offline = jobRepository.markOfflineWorkers(heartbeatBefore);
        List<Map<String, Object>> stale = jdbc.queryForList(
                "SELECT e.exec_id, e.job_id, e.shard_index FROM job_execution e " +
                        "JOIN worker w ON w.worker_id = e.worker_id " +
                        "WHERE w.status = 0 AND e.status IN (0,1)");
        List<String> released = new java.util.ArrayList<>();
        for (Map<String, Object> row : stale) {
            String execId = String.valueOf(row.get("exec_id"));
            int rows = jdbc.update("UPDATE job_execution SET status = 0, worker_id = '', attempt = 0, " +
                    "cancel_requested = 0, start_time = NULL WHERE exec_id = ? AND status IN (0,1)", execId);
            if (rows == 1) {
                jdbc.update("INSERT IGNORE INTO retry_queue(exec_id, retry_at, retry_count, reason, status) " +
                        "VALUES (?, NOW(3), 0, 'worker-offline', 0)", execId);
                released.add(execId);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("markedOfflineWorkers", offline);
        out.put("releasedExecutions", released);
        return out;
    }
}