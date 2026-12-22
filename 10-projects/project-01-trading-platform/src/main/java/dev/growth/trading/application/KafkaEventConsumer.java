package dev.growth.trading.application;

import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.WakeupException;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/**
 * T-P3 真实 MQ 消费端：Kafka 消费者，读取 Outbox 投递的事件并调用 OutboxConsumer 幂等消费。
 * - 启用条件：trading.mq.consumer-enabled=true（默认 false）；
 * - 手动提交 offset（业务成功后提交），配合消费端 event_id 幂等（重复投递不产生二次副作用）；
 * - 后台守护线程轮询，shutdown 时 wakeup 退出。
 * 事件 value 为 KafkaMessageSink 写入的 JSON；本实现按字符串提取 eventId/eventType/aggregateId 字段，避免引入 JSON 依赖。
 */
@Component
@ConditionalOnProperty(name = "trading.mq.consumer-enabled", havingValue = "true")
public class KafkaEventConsumer {
    private static final Logger log = LoggerFactory.getLogger(KafkaEventConsumer.class);

    private final KafkaConsumer<String, String> consumer;
    private final OutboxConsumer outboxConsumer;
    private final String topic;
    private final AtomicLong consumed = new AtomicLong();
    private final AtomicLong duplicates = new AtomicLong();
    private final List<Thread> workers = new CopyOnWriteArrayList<>();
    private volatile boolean running = true;

    public KafkaEventConsumer(@Value("${trading.mq.bootstrap-servers:127.0.0.1:9092}") String bootstrapServers,
                              @Value("${trading.mq.topic:trading-events}") String topic,
                              @Value("${trading.mq.group-id:trading-consumer-group}") String groupId,
                              OutboxConsumer outboxConsumer) {
        this.topic = topic;
        this.outboxConsumer = outboxConsumer;
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ConsumerConfig.GROUP_ID_CONFIG, groupId);
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.MAX_POLL_RECORDS_CONFIG, "50");
        this.consumer = new KafkaConsumer<>(props);
    }

    @PostConstruct
    public void start() {
        consumer.subscribe(List.of(topic));
        Thread thread = new Thread(this::pollLoop, "kafka-event-consumer");
        thread.setDaemon(true);
        thread.start();
        workers.add(thread);
    }

    private void pollLoop() {
        try {
            while (running) {
                ConsumerRecords<String, String> records = consumer.poll(Duration.ofMillis(500));
                for (ConsumerRecord<String, String> record : records) {
                    String eventId = extract(record.value(), "eventId");
                    String eventType = extract(record.value(), "eventType");
                    String aggregateId = extract(record.value(), "aggregateId");
                    if (eventId == null || eventType == null) {
                        log.warn("skip malformed record offset={} value={}", record.offset(), record.value());
                    } else if (outboxConsumer.consume(eventId, eventType, aggregateId == null ? "" : aggregateId)) {
                        consumed.incrementAndGet();
                    } else {
                        duplicates.incrementAndGet();
                    }
                    Map<TopicPartition, OffsetAndMetadata> offset = Map.of(
                            new TopicPartition(record.topic(), record.partition()),
                            new OffsetAndMetadata(record.offset() + 1));
                    consumer.commitSync(offset);
                }
            }
        } catch (WakeupException ignored) {
            // shutdown signal
        } catch (RuntimeException e) {
            log.warn("kafka consumer loop error: {}", e.getMessage());
        }
    }

    @PreDestroy
    public void stop() {
        running = false;
        try {
            consumer.wakeup();
        } catch (RuntimeException ignored) {
            // best-effort
        }
        for (Thread worker : workers) {
            try {
                worker.join(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        try {
            consumer.close();
        } catch (RuntimeException ignored) {
            // best-effort
        }
    }

    public long consumedCount() {
        return consumed.get();
    }

    public long duplicateCount() {
        return duplicates.get();
    }

    /** 极简 JSON 字段提取（value 为固定生成格式，避免引入 JSON 依赖）。 */
    static String extract(String json, String field) {
        if (json == null) {
            return null;
        }
        String key = "\"" + field + "\":\"";
        int start = json.indexOf(key);
        if (start < 0) {
            return null;
        }
        start += key.length();
        int end = json.indexOf('"', start);
        return end < 0 ? null : json.substring(start, end);
    }
}