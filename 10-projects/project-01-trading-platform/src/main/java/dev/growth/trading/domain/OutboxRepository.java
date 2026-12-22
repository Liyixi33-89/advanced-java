package dev.growth.trading.domain;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Repository
public class OutboxRepository {
    private final JdbcTemplate jdbc;

    public OutboxRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public String insert(String aggregateType, String aggregateId, String eventType, String payload) {
        String eventId = UUID.randomUUID().toString().replace("-", "");
        jdbc.update("INSERT INTO outbox_event(event_id, aggregate_type, aggregate_id, event_type, payload, status, retry_count) " +
                        "VALUES (?,?,?,?,?,0,0)",
                eventId, aggregateType, aggregateId, eventType, payload);
        return eventId;
    }

    /** 扫描可投递事件：待发送且 next_retry_at 为空或已到期。 */
    public List<Map<String, Object>> findPending(int limit) {
        return jdbc.queryForList("SELECT event_id, aggregate_type, aggregate_id, event_type, payload, retry_count " +
                "FROM outbox_event WHERE status = 0 AND (next_retry_at IS NULL OR next_retry_at <= NOW(3)) " +
                "ORDER BY id LIMIT ?", limit);
    }

    public void markSent(String eventId) {
        jdbc.update("UPDATE outbox_event SET status = 1, next_retry_at = NULL WHERE event_id = ? AND status = 0", eventId);
    }

    /** 投递失败：重试次数+1；达到 maxRetries 进入死信 status=3，否则设置退避重试时间。 */
    public void markRetry(String eventId, int retryCount, LocalDateTime nextRetryAt, boolean dead) {
        jdbc.update("UPDATE outbox_event SET retry_count = ?, next_retry_at = ?, status = ? " +
                        "WHERE event_id = ? AND status = 0",
                retryCount, dead ? null : Timestamp.valueOf(nextRetryAt), dead ? 3 : 0, eventId);
    }

    public Map<String, Object> findByEventId(String eventId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT event_id, event_type, status, retry_count, next_retry_at FROM outbox_event WHERE event_id = ?", eventId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** 消费成功后标记为已消费（status=2），仅当已发送或待消费时。 */
    public void markConsumed(String eventId) {
        jdbc.update("UPDATE outbox_event SET status = 2 WHERE event_id = ? AND status IN (0,1)", eventId);
    }

    public List<Map<String, Object>> findByAggregate(String aggregateId) {
        return jdbc.queryForList("SELECT event_id, event_type, status, retry_count FROM outbox_event " +
                "WHERE aggregate_id = ? ORDER BY id", aggregateId);
    }

    public int countByStatus(int status) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM outbox_event WHERE status = ?", Integer.class, status);
        return count == null ? 0 : count;
    }

    public int countAll() {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM outbox_event", Integer.class);
        return count == null ? 0 : count;
    }
}