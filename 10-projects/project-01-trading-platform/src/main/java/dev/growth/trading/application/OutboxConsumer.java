package dev.growth.trading.application;

import dev.growth.trading.domain.OutboxRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

/**
 * T-P2 消费端幂等：以 event_id 唯一键去重；同一事件重复消费只产生一次副作用。
 */
@Service
public class OutboxConsumer {
    private final OutboxRepository outboxRepository;
    private final JdbcTemplate jdbc;

    public OutboxConsumer(OutboxRepository outboxRepository, JdbcTemplate jdbc) {
        this.outboxRepository = outboxRepository;
        this.jdbc = jdbc;
    }

    /** 模拟 MQ 投递到消费端：按 event_id 幂等处理并记录 order_notification。 */
    @Transactional
    public boolean consume(String eventId, String eventType, String aggregateId) {
        int inserted = jdbc.update("INSERT IGNORE INTO consumed_event(event_id, event_type) VALUES (?,?)",
                eventId, eventType);
        if (inserted == 0) {
            return false; // 已消费过
        }
        jdbc.update("INSERT INTO order_notification(event_id, order_no, event_type) VALUES (?,?,?)",
                eventId, aggregateId, eventType);
        outboxRepository.markConsumed(eventId);
        return true;
    }

    public int countNotifications(String orderNo) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM order_notification WHERE order_no = ?",
                Integer.class, orderNo);
        return count == null ? 0 : count;
    }

    public List<Map<String, Object>> notifications(String orderNo) {
        return jdbc.queryForList("SELECT event_id, order_no, event_type FROM order_notification WHERE order_no = ?", orderNo);
    }
}