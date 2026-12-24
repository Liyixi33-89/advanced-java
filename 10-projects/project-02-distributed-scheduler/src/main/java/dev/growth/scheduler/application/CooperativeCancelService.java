package dev.growth.scheduler.application;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * S-P3 协作式超时中断（最小实现）：
 * - 调度侧把超时执行的 cancel_requested 置为 1（不直接杀线程，避免破坏业务状态）；
 * - Worker 在执行循环的「安全停止点」调用 {@link #shouldStop(String)} 检查是否需要停止：
 *   返回 true 时 Worker 主动收尾（把执行标记为 CANCELLED/TIMEOUT 并停止后续工作）；
 * - 这样「超时」不是强杀，而是协作式收敛，保证执行状态一致。
 */
@Service
public class CooperativeCancelService {
    private final JdbcTemplate jdbc;

    public CooperativeCancelService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void ensureColumn() {
        // cancel_requested 已由 schema.sql 建表时创建；保留方法仅为兼容旧调用
    }

    /** 调度侧请求协作中断（只对 RUNNING 有效）。 */
    public int requestCancel(String execId) {
        return jdbc.update("UPDATE job_execution SET cancel_requested = 1 WHERE exec_id = ? AND status = 1",
                execId);
    }

    /** Worker 安全停止点检查：返回 true 时应主动收尾停止。 */
    public boolean shouldStop(String execId) {
        Integer flag = jdbc.query("SELECT cancel_requested FROM job_execution WHERE exec_id = ?",
                rs -> rs.next() ? rs.getInt(1) : null, execId);
        return flag != null && flag == 1;
    }

    /**
     * Worker 响应停止：把 cancel_requested=1 的 RUNNING 执行收敛为 CANCELLED(5)。
     * workerId 非空时要求是当前持有者（重派后旧 Worker 不能确认取消）。
     */
    public boolean acknowledgeCancel(String execId, String workerId) {
        if (workerId == null || workerId.isBlank()) {
            return jdbc.update("UPDATE job_execution SET status = 5, end_time = NOW(3), error_msg = 'canceled' " +
                    "WHERE exec_id = ? AND status = 1 AND cancel_requested = 1", execId) == 1;
        }
        return jdbc.update("UPDATE job_execution SET status = 5, end_time = NOW(3), error_msg = 'canceled' " +
                "WHERE exec_id = ? AND status = 1 AND cancel_requested = 1 AND worker_id = ?", execId, workerId) == 1;
    }

    /** 批量把超时（start_time 早于 now-timeout）的 RUNNING 执行标记 cancel_requested，等待 Worker 协作停止。 */
    public int requestCancelForTimeouts(String jobKey, int timeoutSec, java.time.LocalDateTime now) {
        return jdbc.update("UPDATE job_execution SET cancel_requested = 1 " +
                        "WHERE job_key = ? AND status = 1 AND start_time < ?",
                jobKey, java.sql.Timestamp.valueOf(now.minusSeconds(timeoutSec)));
    }

    public Map<String, Object> status(String execId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT exec_id, status, cancel_requested, attempt, worker_id FROM job_execution WHERE exec_id = ?", execId);
        Map<String, Object> out = new LinkedHashMap<>();
        if (!rows.isEmpty()) {
            out.put("execId", execId);
            out.put("status", rows.get(0).get("status"));
            out.put("cancelRequested", rows.get(0).get("cancel_requested"));
        }
        return out;
    }
}