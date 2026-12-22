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

    public List<Map<String, Object>> findPending(int limit) {
        return jdbc.queryForList("SELECT event_id, event_type, payload, retry_count FROM outbox_event " +
                "WHERE status = 0 ORDER BY id LIMIT ?", limit);
    }

    public void markSent(String eventId) {
        jdbc.update("UPDATE outbox_event SET status = 1 WHERE event_id = ?", eventId);
    }

    public void markRetry(String eventId, int retryCount, LocalDateTime nextRetryAt, boolean dead) {
        jdbc.update("UPDATE outbox_event SET retry_count = ?, next_retry_at = ?, status = ? WHERE event_id = ?",
                retryCount, Timestamp.valueOf(nextRetryAt), dead ? 3 : 0, eventId);
    }
}