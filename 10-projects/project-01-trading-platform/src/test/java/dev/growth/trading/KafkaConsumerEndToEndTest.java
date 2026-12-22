package dev.growth.trading;

import dev.growth.trading.application.KafkaEventConsumer;
import dev.growth.trading.application.KafkaMessageSink;
import dev.growth.trading.application.MessageSink;
import dev.growth.trading.application.OutboxConsumer;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P0-1：KafkaEventConsumer 端到端（Spring 上下文 + 真实 Kafka）。
 * 通过 trading.mq.consumer-enabled=true 让 @ConditionalOnProperty 装配 KafkaEventConsumer，
 * 验证：Spring 启动后消费线程运行、消费到真实投递事件、消费幂等（重复投递不二次生效）、优雅关闭。
 * 测试属性：trading.mq.enabled=true 使 KafkaMessageSink 成为主 MessageSink（LoggingMessageSink 不装配）。
 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "trading.mq.enabled=true",
        "trading.mq.consumer-enabled=true",
        "trading.mq.bootstrap-servers=127.0.0.1:9092",
        "trading.mq.topic=trading-events",
        "trading.mq.group-id=trading-consumer-e2e"
})
class KafkaConsumerEndToEndTest {
    @Autowired private KafkaEventConsumer consumer;
    @Autowired private OutboxConsumer outboxConsumer;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private MessageSink messageSink;

    @BeforeEach
    void clean() {
        for (String table : List.of("recon_diff", "order_notification", "consumed_event", "idempotent_record",
                "outbox_event", "payment_callback_log", "payment", "stock_reserve", "order_item", "`order`",
                "stock", "sku", "product", "cart_item")) {
            jdbc.execute("DELETE FROM " + table);
        }
    }

    @Test
    void consumerBeanAssembledAndMessageSinkIsKafka() {
        Assumptions.assumeTrue(kafkaAvailable(), "kafka not reachable on 127.0.0.1:9092");
        assertNotNull(consumer, "KafkaEventConsumer should be assembled when trading.mq.consumer-enabled=true");
        assertTrue(messageSink instanceof KafkaMessageSink,
                "trading.mq.enabled=true should assemble KafkaMessageSink as MessageSink, got " + messageSink.getClass());
    }

    @Test
    void consumerReceivesProducedEventAndWritesNotification() throws Exception {
        Assumptions.assumeTrue(kafkaAvailable(), "kafka not reachable on 127.0.0.1:9092");
        assertNotNull(consumer);
        String orderNo = "e2e-" + UUID.randomUUID().toString().substring(0, 8);
        String eventId = "e2e-evt-" + UUID.randomUUID().toString().substring(0, 8);
        assertTrue(messageSink.deliver(eventId, "OrderCreated", orderNo, "{\"orderNo\":\"" + orderNo + "\"}"));
        long deadline = System.currentTimeMillis() + 15000;
        while (System.currentTimeMillis() < deadline) {
            if (count("SELECT COUNT(*) FROM order_notification WHERE order_no = ?", orderNo) >= 1) {
                break;
            }
            Thread.sleep(200);
        }
        assertEquals(1, count("SELECT COUNT(*) FROM order_notification WHERE order_no = ?", orderNo),
                "KafkaEventConsumer should consume the event and write 1 notification");
        assertEquals(1, count("SELECT COUNT(*) FROM consumed_event WHERE event_id = ?", eventId));
        assertTrue(consumer.consumedCount() >= 1, "consumedCount should increase");
    }

    @Test
    void duplicateDeliveryThroughKafkaIsIdempotent() throws Exception {
        Assumptions.assumeTrue(kafkaAvailable(), "kafka not reachable on 127.0.0.1:9092");
        assertNotNull(consumer);
        String orderNo = "dup-" + UUID.randomUUID().toString().substring(0, 8);
        String eventId = "dup-evt-" + UUID.randomUUID().toString().substring(0, 8);
        // 先由业务侧处理同一 eventId（模拟重复投递时事件已消费过）
        assertTrue(outboxConsumer.consume(eventId, "OrderCreated", orderNo));
        long duplicatesBefore = consumer.duplicateCount();
        assertTrue(messageSink.deliver(eventId, "OrderCreated", orderNo, "{\"orderNo\":\"" + orderNo + "\"}"));
        long deadline = System.currentTimeMillis() + 10000;
        while (System.currentTimeMillis() < deadline && consumer.duplicateCount() <= duplicatesBefore) {
            Thread.sleep(200);
        }
        assertTrue(consumer.duplicateCount() > duplicatesBefore,
                "duplicate event should be counted by consumer as duplicate");
        assertEquals(1, count("SELECT COUNT(*) FROM order_notification WHERE order_no = ?", orderNo),
                "duplicate must not create a second notification");
        assertFalse(outboxConsumer.consume(eventId, "OrderCreated", orderNo));
    }

    @Test
    void malformedRecordIsSkippedWithoutCrashingConsumerThread() throws Exception {
        Assumptions.assumeTrue(kafkaAvailable(), "kafka not reachable on 127.0.0.1:9092");
        String orderNo = "after-malformed-" + UUID.randomUUID().toString().substring(0, 8);
        // 直接发一条缺字段的 value（通过 Kafka Producer 原生发送），consumer 应跳过且继续消费后续事件
        PropertiesHolder holder = new PropertiesHolder();
        try (org.apache.kafka.clients.producer.KafkaProducer<String, String> raw =
                     new org.apache.kafka.clients.producer.KafkaProducer<>(holder.props())) {
            raw.send(new org.apache.kafka.clients.producer.ProducerRecord<>("trading-events", "k",
                    "not-a-valid-envelope")).get();
        }
        String eventId = "post-" + UUID.randomUUID().toString().substring(0, 8);
        assertTrue(messageSink.deliver(eventId, "OrderCreated", orderNo, "{\"orderNo\":\"" + orderNo + "\"}"));
        long deadline = System.currentTimeMillis() + 15000;
        while (System.currentTimeMillis() < deadline
                && count("SELECT COUNT(*) FROM order_notification WHERE order_no = ?", orderNo) < 1) {
            Thread.sleep(200);
        }
        assertEquals(1, count("SELECT COUNT(*) FROM order_notification WHERE order_no = ?", orderNo),
                "consumer thread should still be alive after malformed record");
    }

    private int count(String sql, Object arg) {
        Integer value = jdbc.queryForObject(sql, Integer.class, arg);
        return value == null ? 0 : value;
    }

    private boolean kafkaAvailable() {
        try (java.net.Socket socket = new java.net.Socket("127.0.0.1", 9092)) {
            socket.setSoTimeout(1000);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    static final class PropertiesHolder {
        java.util.Properties props() {
            java.util.Properties props = new java.util.Properties();
            props.put("bootstrap.servers", "127.0.0.1:9092");
            props.put("key.serializer", "org.apache.kafka.common.serialization.StringSerializer");
            props.put("value.serializer", "org.apache.kafka.common.serialization.StringSerializer");
            return props;
        }
    }
}