package dev.growth.trading.application;

import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.serialization.StringSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import jakarta.annotation.PreDestroy;
import java.util.Properties;
import java.util.concurrent.TimeUnit;

/**
 * T-P3 真实 MQ 接入（ADR-008）：Kafka 生产者实现 MessageSink。
 * - 启用条件：trading.mq.enabled=true（默认 false，走日志实现 LoggingMessageSink）；
 * - 同步发送（最多等待 ackTimeoutMs），成功返回 true；发送失败/超时返回 false（由 OutboxDispatcher 重试/死信）；
 * - 事件信封：value = JSON{eventId,eventType,aggregateId,payload}，key = aggregateId（同聚合保序）。
 */
@Component
@ConditionalOnProperty(name = "trading.mq.enabled", havingValue = "true")
public class KafkaMessageSink implements MessageSink {
    private static final Logger log = LoggerFactory.getLogger(KafkaMessageSink.class);

    private final KafkaProducer<String, String> producer;
    private final String topic;
    private final long ackTimeoutMs;

    public KafkaMessageSink(@Value("${trading.mq.bootstrap-servers:127.0.0.1:9092}") String bootstrapServers,
                            @Value("${trading.mq.topic:trading-events}") String topic,
                            @Value("${trading.mq.ack-timeout-ms:3000}") long ackTimeoutMs) {
        this.topic = topic;
        this.ackTimeoutMs = ackTimeoutMs;
        Properties props = new Properties();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        props.put(ProducerConfig.ACKS_CONFIG, "all");
        props.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, "true");
        props.put(ProducerConfig.RETRIES_CONFIG, "3");
        props.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, "5000");
        props.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, "3000");
        props.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, String.valueOf(ackTimeoutMs));
        this.producer = new KafkaProducer<>(props);
    }

    @Override
    public boolean deliver(String eventId, String eventType, String aggregateId, String payload) {
        String value = "{\"eventId\":\"" + escape(eventId) + "\",\"eventType\":\"" + escape(eventType)
                + "\",\"aggregateId\":\"" + escape(aggregateId) + "\",\"payload\":\"" + escape(payload) + "\"}";
        ProducerRecord<String, String> record = new ProducerRecord<>(topic, aggregateId, value);
        try {
            RecordMetadata metadata = producer.send(record).get(ackTimeoutMs, TimeUnit.MILLISECONDS);
            log.info("kafka delivered eventId={} eventType={} partition={} offset={}",
                    eventId, eventType, metadata.partition(), metadata.offset());
            return true;
        } catch (Exception e) {
            log.warn("kafka deliver failed eventId={} eventType={}: {}", eventId, eventType, e.getMessage());
            return false;
        }
    }

    @PreDestroy
    public void close() {
        try {
            producer.close();
        } catch (RuntimeException ignored) {
            // best-effort
        }
    }

    private static String escape(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}