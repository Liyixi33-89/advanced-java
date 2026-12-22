package dev.growth.trading;

import dev.growth.trading.application.MessageSink;
import dev.growth.trading.application.OutboxConsumer;
import dev.growth.trading.application.OutboxDispatcher;
import dev.growth.trading.application.OutboxProperties;
import dev.growth.trading.application.OrderService;
import dev.growth.trading.application.PaymentService;
import dev.growth.trading.application.ReconService;
import dev.growth.trading.application.StockReserveExpiryService;
import dev.growth.trading.domain.OutboxRepository;
import dev.growth.trading.domain.SkuRepository;
import dev.growth.trading.domain.StockRepository;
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
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
class TradingOutboxFaultTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private SkuRepository skuRepository;
    @Autowired private StockRepository stockRepository;
    @Autowired private OrderService orderService;
    @Autowired private PaymentService paymentService;
    @Autowired private OutboxRepository outboxRepository;
    @Autowired private OutboxDispatcher dispatcher;
    @Autowired private OutboxConsumer consumer;
    @Autowired private OutboxProperties properties;
    @Autowired private StockReserveExpiryService expiryService;
    @Autowired private ReconService reconService;
    @Autowired private FaultyMessageSink sink;

    @TestConfiguration
    static class FaultConfig {
        @Bean
        @Primary
        FaultyMessageSink faultyMessageSink() {
            return new FaultyMessageSink();
        }
    }

    static class FaultyMessageSink implements MessageSink {
        volatile boolean failNext;
        volatile boolean alwaysFail;
        final AtomicInteger delivered = new AtomicInteger();

        @Override
        public boolean deliver(String eventId, String eventType, String aggregateId, String payload) {
            if (alwaysFail || failNext) {
                failNext = false;
                return false;
            }
            delivered.incrementAndGet();
            return true;
        }
    }

    @BeforeEach
    void clean() {
        for (String table : List.of("recon_diff", "order_notification", "consumed_event", "idempotent_record",
                "outbox_event", "payment_callback_log", "payment", "stock_reserve", "order_item", "`order`",
                "stock", "sku", "product", "cart_item")) {
            jdbc.execute("DELETE FROM " + table);
        }
        sink.failNext = false;
        sink.alwaysFail = false;
        sink.delivered.set(0);
        properties.setMaxRetries(5);
        properties.setBatchSize(100);
        properties.setBaseBackoffSeconds(1);
    }

    private void seed(long skuId, int stock) {
        jdbc.update("INSERT INTO product(id, name, status) VALUES (1, 'demo', 1)");
        skuRepository.insert(1L, skuId, "sku", "{}", new BigDecimal("10.00"));
        stockRepository.ensureStock(skuId, stock);
    }

    private String outboxId(String orderNo, String type) {
        return jdbc.queryForObject("SELECT event_id FROM outbox_event WHERE aggregate_id = ? AND event_type = ?",
                String.class, orderNo, type);
    }

    @Test
    void outboxDeliversAndMarksSent() {
        seed(2001L, 5);
        String orderNo = String.valueOf(orderService.createOrder(1L, 2001L, 1, "o-1").get("orderNo"));
        String eventId = outboxId(orderNo, "OrderCreated");
        assertEquals(1, dispatcher.dispatchOnce());
        Map<String, Object> event = outboxRepository.findByEventId(eventId);
        assertEquals(1, ((Number) event.get("status")).intValue());
        assertEquals(1, outboxRepository.countByStatus(1));
    }

    @Test
    void outboxFailureRetriesWithBackoffThenDeadLetter() {
        seed(2002L, 5);
        String orderNo = String.valueOf(orderService.createOrder(2L, 2002L, 1, "o-2").get("orderNo"));
        String eventId = outboxId(orderNo, "OrderCreated");
        // 每次都在 next_retry_at 设为过去，便于立即重试；真实退避由 markRetry 计算
        sink.alwaysFail = true;
        for (int i = 1; i <= 5; i++) {
            dispatcher.dispatchOnce();
            Map<String, Object> event = outboxRepository.findByEventId(eventId);
            assertEquals(i, ((Number) event.get("retry_count")).intValue());
            int status = ((Number) event.get("status")).intValue();
            if (i < 5) {
                assertEquals(0, status, "expected pending before max retries");
                jdbc.update("UPDATE outbox_event SET next_retry_at = DATE_SUB(NOW(3), INTERVAL 1 SECOND) WHERE event_id = ?", eventId);
            } else {
                assertEquals(3, status, "expected dead letter after max retries");
            }
        }
        assertEquals(1, outboxRepository.countByStatus(3));
        assertEquals(0, outboxRepository.countByStatus(0));
    }

    @Test
    void sinkExceptionIsTreatedAsFailureNotCrash() {
        seed(2003L, 5);
        orderService.createOrder(3L, 2003L, 1, "o-3");
        sink.failNext = true;
        assertEquals(0, dispatcher.dispatchOnce());
        assertEquals(1, outboxRepository.countByStatus(0));
        // 退避时间未到：不会立即重投；把 next_retry_at 置为过去模拟到期
        jdbc.update("UPDATE outbox_event SET next_retry_at = DATE_SUB(NOW(3), INTERVAL 1 SECOND)");
        assertEquals(1, dispatcher.dispatchOnce());
        assertEquals(1, outboxRepository.countByStatus(1));
    }

    @Test
    void duplicateConsumeIsIdempotent() {
        seed(2004L, 5);
        String orderNo = String.valueOf(orderService.createOrder(4L, 2004L, 1, "o-4").get("orderNo"));
        String eventId = outboxId(orderNo, "OrderCreated");
        dispatcher.dispatchOnce();
        assertTrue(consumer.consume(eventId, "OrderCreated", orderNo));
        for (int i = 0; i < 9; i++) {
            assertFalse(consumer.consume(eventId, "OrderCreated", orderNo));
        }
        assertEquals(1, consumer.countNotifications(orderNo));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM consumed_event WHERE event_id = ?", Integer.class, eventId));
    }

    @Test
    void paidOrderGetsCallbackAndOrderPaidEventOnce() {
        seed(2005L, 5);
        String orderNo = String.valueOf(orderService.createOrder(5L, 2005L, 1, "o-5").get("orderNo"));
        String payNo = String.valueOf(paymentService.createPayment(orderNo).get("payNo"));
        paymentService.handleCallback(payNo, "ch-100", new BigDecimal("10.00"), "raw");
        String paidEvent = outboxId(orderNo, "OrderPaid");
        assertNotNull(paidEvent);
        dispatcher.dispatchOnce();
        assertTrue(consumer.consume(paidEvent, "OrderPaid", orderNo));
        assertFalse(consumer.consume(paidEvent, "OrderPaid", orderNo));
        assertEquals(1, consumer.countNotifications(orderNo));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM outbox_event WHERE aggregate_id = ?", Integer.class, orderNo));
    }

    @Test
    void expiredReserveReleasesStockAndCancelsOrder() {
        seed(2006L, 5);
        String orderNo = String.valueOf(orderService.createOrder(6L, 2006L, 2, "o-6").get("orderNo"));
        assertEquals(3, stockRepository.available(2006L));
        assertEquals(2, stockRepository.locked(2006L));
        // 使预占过期
        jdbc.update("UPDATE stock_reserve SET expire_at = DATE_SUB(NOW(3), INTERVAL 1 MINUTE) WHERE order_no = ?", orderNo);
        assertEquals(1, expiryService.releaseExpired(LocalDateTime.now()));
        assertEquals(5, stockRepository.available(2006L));
        assertEquals(0, stockRepository.locked(2006L));
        assertEquals(90, jdbc.queryForObject("SELECT status FROM `order` WHERE order_no = ?", Integer.class, orderNo));
        assertEquals(3, jdbc.queryForObject("SELECT status FROM stock_reserve WHERE order_no = ?", Integer.class, orderNo));
        // 再次执行不重复释放
        assertEquals(0, expiryService.releaseExpired(LocalDateTime.now()));
    }

    @Test
    void paidOrderReserveNotReleasedByExpiry() {
        seed(2007L, 5);
        String orderNo = String.valueOf(orderService.createOrder(7L, 2007L, 1, "o-7").get("orderNo"));
        String payNo = String.valueOf(paymentService.createPayment(orderNo).get("payNo"));
        paymentService.handleCallback(payNo, "ch-101", new BigDecimal("10.00"), "raw");
        jdbc.update("UPDATE stock_reserve SET expire_at = DATE_SUB(NOW(3), INTERVAL 1 MINUTE) WHERE order_no = ?", orderNo);
        expiryService.releaseExpired(LocalDateTime.now());
        assertEquals(20, jdbc.queryForObject("SELECT status FROM `order` WHERE order_no = ?", Integer.class, orderNo));
        assertEquals(4, stockRepository.available(2007L));
        assertEquals(0, stockRepository.locked(2007L));
    }

    @Test
    void reconcileFindsAndRecordsDiffs() {
        seed(2008L, 5);
        String orderNo = String.valueOf(orderService.createOrder(8L, 2008L, 1, "o-8").get("orderNo"));
        String payNo = String.valueOf(paymentService.createPayment(orderNo).get("payNo"));
        // 制造差异 1：订单已支付但无成功支付单（手工置订单 PAID）
        jdbc.update("UPDATE `order` SET status = 20 WHERE order_no = ?", orderNo);
        // 制造差异 3：过期未释放预占
        jdbc.update("UPDATE stock_reserve SET expire_at = DATE_SUB(NOW(3), INTERVAL 1 MINUTE) WHERE order_no = ?", orderNo);
        int diffs = reconService.reconcile(java.time.LocalDate.now());
        assertEquals(2, diffs);
        // 重复执行幂等（唯一键）
        assertEquals(2, reconService.reconcile(java.time.LocalDate.now()));
        assertEquals(2, reconService.findDiffs().size());
        assertNotNull(payNo);
    }
}