package dev.growth.trading.application;

import dev.growth.trading.domain.OutboxRepository;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * T-P2 Outbox 投递器：扫描 pending → 投递 → 成功标记已发送；
 * 失败按指数退避重试，达到 maxRetries 进入死信（status=3）。
 * 投递目标通过 {@link MessageSink} 注入（默认日志实现；测试可注入故障模拟）。
 */
@Service
public class OutboxDispatcher {
    public static final int STATUS_PENDING = 0;
    public static final int STATUS_SENT = 1;
    public static final int STATUS_DEAD = 3;

    private final OutboxRepository outboxRepository;
    private final MessageSink sink;
    private final OutboxProperties properties;

    public OutboxDispatcher(OutboxRepository outboxRepository, MessageSink sink, OutboxProperties properties) {
        this.outboxRepository = outboxRepository;
        this.sink = sink;
        this.properties = properties;
    }

    /** 扫描并投递一批；返回本次已发送数量。 */
    public int dispatchOnce() {
        List<Map<String, Object>> pending = outboxRepository.findPending(properties.batchSize());
        int sent = 0;
        for (Map<String, Object> event : pending) {
            String eventId = String.valueOf(event.get("event_id"));
            String eventType = String.valueOf(event.get("event_type"));
            String aggregateId = String.valueOf(event.get("aggregate_id"));
            String payload = String.valueOf(event.get("payload"));
            int retryCount = ((Number) event.get("retry_count")).intValue();
            if (deliver(eventId, eventType, aggregateId, payload)) {
                outboxRepository.markSent(eventId);
                sent++;
            } else {
                int nextRetry = retryCount + 1;
                boolean dead = nextRetry >= properties.maxRetries();
                LocalDateTime nextRetryAt = LocalDateTime.now()
                        .plusSeconds((long) Math.pow(2, Math.min(nextRetry, 10)) * properties.baseBackoffSeconds());
                outboxRepository.markRetry(eventId, nextRetry, nextRetryAt, dead);
            }
        }
        return sent;
    }

    private boolean deliver(String eventId, String eventType, String aggregateId, String payload) {
        try {
            return sink.deliver(eventId, eventType, aggregateId, payload);
        } catch (RuntimeException deliveryError) {
            return false;
        }
    }
}