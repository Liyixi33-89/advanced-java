package dev.growth.trading.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** 未启用真实 MQ（trading.mq.enabled=false，默认）时的日志投递实现。 */
@Component
@ConditionalOnProperty(name = "trading.mq.enabled", havingValue = "false", matchIfMissing = true)
public class LoggingMessageSink implements MessageSink {
    private static final Logger log = LoggerFactory.getLogger(LoggingMessageSink.class);

    @Override
    public boolean deliver(String eventId, String eventType, String aggregateId, String payload) {
        log.info("deliver eventId={} eventType={} aggregateId={}", eventId, eventType, aggregateId);
        return true;
    }
}