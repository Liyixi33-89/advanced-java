package dev.growth.trading.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class LoggingMessageSink implements MessageSink {
    private static final Logger log = LoggerFactory.getLogger(LoggingMessageSink.class);

    @Override
    public boolean deliver(String eventId, String eventType, String aggregateId, String payload) {
        log.info("deliver eventId={} eventType={} aggregateId={}", eventId, eventType, aggregateId);
        return true;
    }
}