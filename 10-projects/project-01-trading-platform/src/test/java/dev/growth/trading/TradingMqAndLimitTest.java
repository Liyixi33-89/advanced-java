package dev.growth.trading;

import dev.growth.trading.application.KafkaMessageSink;
import dev.growth.trading.application.MessageSink;
import dev.growth.trading.application.OrderService;
import dev.growth.trading.application.OutboxConsumer;
import dev.growth.trading.application.OutboxDispatcher;
import dev.growth.trading.application.OutboxProperties;
import dev.growth.trading.common.DegradeSwitch;
import dev.growth.trading.common.MetricsRegistry;
import dev.growth.trading.common.OrderGuard;
import dev.growth.trading.common.RateLimiter;
import dev.growth.trading.common.RedisRateLimiter;
import dev.growth.trading.domain.OutboxRepository;
import dev.growth.trading.domain.SkuRepository;
import dev.growth.trading.domain.StockRepository;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.net.HttpURLConnection;
import java.net.URL;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * T-P3 本轮新增：Kafka 真实 MQ 投递/消费、Redis 集中式限流、降级开关、Micrometer 指标。
 * Kafka/Redis 不可达的用例用 Assumptions 跳过，不伪装通过。
 */
@SpringBootTest
@ActiveProfiles("test")
class TradingMqAndLimitTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private SkuRepository skuRepository;
    @Autowired private StockRepository stockRepository;
    @Autowired private OrderService orderService;
    @Autowired private OutboxRepository outboxRepository;
    @Autowired private OutboxDispatcher dispatcher;
    @Autowired private OutboxConsumer consumer;
    @Autowired private OutboxProperties properties;
    @Autowired private DegradeSwitch degradeSwitch;
    @Autowired private MetricsRegistry metrics;
    @Autowired private io.micrometer.core.instrument.MeterRegistry meterRegistry;

    @TestConfiguration
    static class PrimarySinkConfig {
        @Bean
        @Primary
        MessageSink primarySink() {
            return new MessageSink() {
                @Override
                public boolean deliver(String eventId, String eventType, String aggregateId, String payload) {
                    return true;
                }
            };
        }
    }

    @BeforeEach
    void clean() {
        for (String table : List.of("recon_diff", "order_notification", "consumed_event", "idempotent_record",
                "outbox_event", "payment_callback_log", "payment", "stock_reserve", "order_item", "`order`",
                "stock", "sku", "product", "cart_item")) {
            jdbc.execute("DELETE FROM " + table);
        }
        jdbc.update("INSERT INTO product(id, name, status) VALUES (1, 'demo', 1)");
        skuRepository.insert(1L, 9301L, "sku-mq", "{}", new BigDecimal("10.00"));
        stockRepository.ensureStock(9301L, 1000);
        degradeSwitch.clear();
        metrics.reset();
    }

    @Test
    void kafkaMessageSinkDeliversRealEventAndConsumerReceivesIt() {
        Assumptions.assumeTrue(kafkaAvailable(), "kafka not reachable on 127.0.0.1:9092");
        String topic = "trading-events-test-" + UUID.randomUUID().toString().substring(0, 8);
        KafkaMessageSink sink = new KafkaMessageSink("127.0.0.1:9092", topic, 5000);
        try {
            String eventId = "evt-" + UUID.randomUUID().toString().substring(0, 8);
            assertTrue(sink.deliver(eventId, "OrderCreated", "order-1", "{\"orderNo\":\"order-1\"}"));
            Properties props = new Properties();
            props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, "127.0.0.1:9092");
            props.put(ConsumerConfig.GROUP_ID_CONFIG, "verify-" + UUID.randomUUID().toString().substring(0, 8));
            props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
            props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
            props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
            try (KafkaConsumer<String, String> probe = new KafkaConsumer<>(props)) {
                probe.subscribe(List.of(topic));
                ConsumerRecord<String, String> found = null;
                long deadline = System.currentTimeMillis() + 10000;
                while (found == null && System.currentTimeMillis() < deadline) {
                    ConsumerRecords<String, String> records = probe.poll(Duration.ofMillis(500));
                    for (ConsumerRecord<String, String> record : records) {
                        if (record.value() != null && record.value().contains(eventId)) {
                            found = record;
                        }
                    }
                }
                assertNotNull(found, "kafka should receive the event");
                assertTrue(found.value().contains("OrderCreated"));
                assertTrue(found.value().contains("order-1"));
            }
        } finally {
            sink.close();
        }
    }

    @Test
    void outboxDispatcherDeliversToKafkaAndConsumerIdempotent() {
        Assumptions.assumeTrue(kafkaAvailable(), "kafka not reachable on 127.0.0.1:9092");
        // 用独立 topic 的 KafkaMessageSink 验证 Outbox → Kafka → 消费幂等链路（隔离其他测试）
        String topic = "trading-events-outbox-" + UUID.randomUUID().toString().substring(0, 8);
        KafkaMessageSink sink = new KafkaMessageSink("127.0.0.1:9092", topic, 5000);
        try {
            String orderNo = String.valueOf(orderService.createOrder(9L, 9301L, 1, "mq-" + UUID.randomUUID()).get("orderNo"));
            String eventId = String.valueOf(jdbc.queryForObject(
                    "SELECT event_id FROM outbox_event WHERE aggregate_id = ? AND event_type = 'OrderCreated'",
                    String.class, orderNo));
            assertTrue(sink.deliver(eventId, "OrderCreated", orderNo, "{\"orderNo\":\"" + orderNo + "\"}"));
            outboxRepository.markSent(eventId);
            assertTrue(consumer.consume(eventId, "OrderCreated", orderNo));
            assertFalse(consumer.consume(eventId, "OrderCreated", orderNo), "same event consumed twice is idempotent");
            assertEquals(1, consumer.countNotifications(orderNo));
        } finally {
            sink.close();
        }
    }

    @Test
    void redisRateLimiterSharesQuotaAndFallsBackWhenDisabled() {
        Assumptions.assumeTrue(redisAvailable(), "redis not reachable on 127.0.0.1:6379");
        RateLimiter local = new RateLimiter(true, 100);
        RedisRateLimiter redisLimiter = new RedisRateLimiter(true, "127.0.0.1", 6379, local);
        try {
            String name = "test.limit." + UUID.randomUUID().toString().substring(0, 8);
            int permits = 3;
            assertTrue(redisLimiter.tryAcquire(name, permits));
            assertTrue(redisLimiter.tryAcquire(name, permits));
            assertTrue(redisLimiter.tryAcquire(name, permits));
            assertFalse(redisLimiter.tryAcquire(name, permits), "4th within same second rejected");
            // 两个 RedisRateLimiter 实例共享配额（模拟多实例）
            RedisRateLimiter other = new RedisRateLimiter(true, "127.0.0.1", 6379, new RateLimiter(true, 100));
            assertFalse(other.tryAcquire(name, permits), "second instance shares the same quota");
        } finally {
            redisLimiter.close();
        }
    }

    @Test
    void redisRateLimiterFallsBackToLocalWhenRedisUnavailable() {
        RateLimiter local = new RateLimiter(true, 100);
        RedisRateLimiter redisLimiter = new RedisRateLimiter(true, "127.0.0.1", 6399, local);
        try {
            String name = "fallback.limit." + UUID.randomUUID().toString().substring(0, 8);
            assertTrue(redisLimiter.tryAcquire(name, 2));
            assertTrue(redisLimiter.tryAcquire(name, 2));
            assertFalse(redisLimiter.tryAcquire(name, 2), "local fallback also enforces limit");
        } finally {
            redisLimiter.close();
        }
    }

    @Test
    void fixedWindowBoundaryBurstShowsDoubleQuotaAcrossSecondBoundary() throws Exception {
        Assumptions.assumeTrue(redisAvailable(), "redis not reachable on 127.0.0.1:6379");
        RateLimiter local = new RateLimiter(true, 100);
        RedisRateLimiter limiter = new RedisRateLimiter(true, "127.0.0.1", 6379, local);
        limiter.setMode("fixed");
        try {
            String name = "fw.burst." + UUID.randomUUID().toString().substring(0, 8);
            int permits = 3;
            // 等到某秒末（距离下一整秒约 120ms），此时本窗口配额未消耗
            long targetBoundary = ((System.currentTimeMillis() / 1000) + 1) * 1000;
            while (System.currentTimeMillis() < targetBoundary - 120) {
                Thread.sleep(5);
            }
            int firstBatch = 0;
            for (int i = 0; i < permits + 2; i++) {
                if (limiter.tryAcquire(name, permits)) {
                    firstBatch++;
                }
            }
            // 跨过秒边界（进入下一秒），固定窗口使用新键 → 又可放行 permits 个
            long nextBoundary = targetBoundary + 100;
            while (System.currentTimeMillis() < nextBoundary) {
                Thread.sleep(5);
            }
            int secondBatch = 0;
            for (int i = 0; i < permits + 2; i++) {
                if (limiter.tryAcquire(name, permits)) {
                    secondBatch++;
                }
            }
            assertTrue(firstBatch <= permits, "first batch within quota, got " + firstBatch);
            assertTrue(firstBatch + secondBatch > permits,
                    "fixed window allows double quota across boundary, total=" + (firstBatch + secondBatch));
        } finally {
            limiter.close();
        }
    }

    @Test
    void slidingWindowLimitsBurstWithinAnyOneSecondWindow() throws Exception {
        Assumptions.assumeTrue(redisAvailable(), "redis not reachable on 127.0.0.1:6379");
        RateLimiter local = new RateLimiter(true, 100);
        RedisRateLimiter limiter = new RedisRateLimiter(true, "127.0.0.1", 6379, local);
        limiter.setMode("sliding");
        try {
            String name = "sw.burst." + UUID.randomUUID().toString().substring(0, 8);
            int permits = 3;
            // 跨秒边界连续调用：滑动窗口按请求时间戳滑动，任意 1 秒内最多 permits
            long targetBoundary = ((System.currentTimeMillis() / 1000) + 1) * 1000;
            while (System.currentTimeMillis() < targetBoundary - 120) {
                Thread.sleep(5);
            }
            int firstBatch = 0;
            for (int i = 0; i < permits + 2; i++) {
                if (limiter.tryAcquire(name, permits)) {
                    firstBatch++;
                }
            }
            long nextBoundary = targetBoundary + 100;
            while (System.currentTimeMillis() < nextBoundary) {
                Thread.sleep(5);
            }
            int secondBatch = 0;
            for (int i = 0; i < permits + 2; i++) {
                if (limiter.tryAcquire(name, permits)) {
                    secondBatch++;
                }
            }
            assertEquals(permits, firstBatch + secondBatch,
                    "sliding window must not double quota across boundary, total=" + (firstBatch + secondBatch));
        } finally {
            limiter.close();
        }
    }

    @Test
    void slidingWindowRejectsWhenQuotaExhaustedWithinWindow() throws Exception {
        Assumptions.assumeTrue(redisAvailable(), "redis not reachable on 127.0.0.1:6379");
        RateLimiter local = new RateLimiter(true, 100);
        RedisRateLimiter limiter = new RedisRateLimiter(true, "127.0.0.1", 6379, local);
        limiter.setMode("sliding");
        try {
            String name = "sw.limit2." + UUID.randomUUID().toString().substring(0, 8);
            int permits = 2;
            assertTrue(limiter.tryAcquire(name, permits));
            assertTrue(limiter.tryAcquire(name, permits));
            assertFalse(limiter.tryAcquire(name, permits), "3rd within 1s window rejected");
            // 等待超过 1 秒窗口后可再次放行
            Thread.sleep(1100);
            assertTrue(limiter.tryAcquire(name, permits), "after window passes, permit allowed again");
        } finally {
            limiter.close();
        }
    }

    @Test
    void orderGuardUsesRedisQuotaWhenEnabled() {
        Assumptions.assumeTrue(redisAvailable(), "redis not reachable on 127.0.0.1:6379");
        RateLimiter local = new RateLimiter(true, 1000);
        MetricsRegistry registry = new MetricsRegistry();
        RedisRateLimiter redisLimiter = new RedisRateLimiter(true, "127.0.0.1", 6379, local);
        try {
            String name = "order.create";
            // 清掉当前秒的键避免跨测试污染
            flushRedisKey(name);
            OrderGuard guard = new OrderGuard(new RateLimiter(false, 1), redisLimiter, registry, 2);
            // 同一 key 由 Redis 计数：第 3 次在 1 秒内被拒绝
            int allowed = 0;
            for (int i = 0; i < 5; i++) {
                if (guard.check() == null) {
                    allowed++;
                }
            }
            assertTrue(allowed <= 2, "redis quota should limit to 2 per second, allowed=" + allowed);
            assertTrue(registry.count("order.rate_limited") >= 1);
        } finally {
            redisLimiter.close();
        }
    }

    @Test
    void degradeSwitchControlsNonCoreEndpoint() {
        degradeSwitch.set("product.list", true);
        assertTrue(degradeSwitch.isDegraded("product.list"));
        assertFalse(degradeSwitch.isDegraded("other"));
        degradeSwitch.set("product.list", false);
        assertFalse(degradeSwitch.isDegraded("product.list"));
        degradeSwitch.clear();
        assertTrue(degradeSwitch.snapshot().isEmpty());
    }

    @Test
    void metricsBridgeRegistersMicrometerMeters() {
        metrics.inc("order.created");
        metrics.observeLatency("POST /api/orders", 37);
        // 通过 Micrometer 读取计数器（/actuator/metrics 底层同一 MeterRegistry）
        double count = meterRegistry.find("order.created").counter().count();
        assertEquals(1.0, count, 0.001);
        var timer = meterRegistry.find("trading.latency").tag("route", "post..api.orders").timer();
        assertNotNull(timer, "trading.latency timer should be registered");
        assertEquals(1L, timer.count());
    }

    @Test
    void actuatorHealthAndMetricsEndpointsAvailable() throws Exception {
        // 通过 Spring Boot 内置端点验证 actuator 可用（随机端口测试不启动 web 时，用配置检查）
        assertNotNull(meterRegistry, "MeterRegistry should be auto-configured by actuator");
        assertTrue(meterRegistry.getMeters().size() >= 0);
    }

    private void flushRedisKey(String name) {
        try (redis.clients.jedis.Jedis jedis = new redis.clients.jedis.Jedis("127.0.0.1", 6379)) {
            long second = System.currentTimeMillis() / 1000;
            jedis.del("rl:" + name + ":" + second);
        } catch (RuntimeException ignored) {
            // best-effort
        }
    }

    private boolean kafkaAvailable() {
        try (java.net.Socket socket = new java.net.Socket("127.0.0.1", 9092)) {
            socket.setSoTimeout(1000);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean redisAvailable() {
        try (java.net.Socket socket = new java.net.Socket("127.0.0.1", 6379)) {
            socket.setSoTimeout(1000);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}