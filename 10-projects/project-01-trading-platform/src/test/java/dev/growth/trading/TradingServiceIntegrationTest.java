package dev.growth.trading;

import dev.growth.trading.application.OrderService;
import dev.growth.trading.application.PaymentService;
import dev.growth.trading.common.BizException;
import dev.growth.trading.domain.OrderRepository;
import dev.growth.trading.domain.PaymentRepository;
import dev.growth.trading.domain.SkuRepository;
import dev.growth.trading.domain.StockRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
class TradingServiceIntegrationTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private SkuRepository skuRepository;
    @Autowired private StockRepository stockRepository;
    @Autowired private OrderRepository orderRepository;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private OrderService orderService;
    @Autowired private PaymentService paymentService;

    @BeforeEach
    void cleanDatabase() {
        for (String table : List.of("idempotent_record", "outbox_event", "payment_callback_log",
                "payment", "stock_reserve", "order_item", "`order`", "stock", "sku", "product", "cart_item")) {
            jdbc.execute("DELETE FROM " + table);
        }
    }

    private void seed(long skuId, Price price, int stock) {
        jdbc.update("INSERT INTO product(id, name, status) VALUES (1, 'demo-product', 1)");
        skuRepository.insert(1L, skuId, "demo-sku", "{}", price.value());
        stockRepository.ensureStock(skuId, stock);
    }

    private interface Price {
        BigDecimal value();
    }

    @Test
    void concurrentLockNeverOversells() throws Exception {
        long skuId = 1001L;
        seed(skuId, () -> new BigDecimal("10.00"), 10);
        int attempts = 100;
        ExecutorService executor = Executors.newFixedThreadPool(32);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> futures = new ArrayList<>();
        for (int i = 0; i < attempts; i++) {
            Callable<Boolean> task = () -> {
                start.await();
                return stockRepository.tryLock(skuId, 1);
            };
            futures.add(executor.submit(task));
        }
        start.countDown();
        int success = 0;
        for (Future<Boolean> future : futures) {
            if (future.get()) {
                success++;
            }
        }
        executor.shutdown();
        assertEquals(10, success);
        assertEquals(0, stockRepository.available(skuId));
        assertEquals(10, stockRepository.locked(skuId));
    }

    @Test
    void createOrderIsIdempotentAndTransactionalWithOutbox() {
        long skuId = 1002L;
        seed(skuId, () -> new BigDecimal("25.50"), 5);
        Map<String, Object> first = orderService.createOrder(7L, skuId, 2, "req-1");
        Map<String, Object> second = orderService.createOrder(7L, skuId, 2, "req-1");
        assertEquals(first.get("orderNo"), second.get("orderNo"));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM `order`", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM outbox_event WHERE event_type='OrderCreated'", Integer.class));
        assertEquals(3, stockRepository.available(skuId));
        assertEquals(2, stockRepository.locked(skuId));
    }

    @Test
    void duplicatePaymentCallbackAppliesOnce() {
        long skuId = 1003L;
        seed(skuId, () -> new BigDecimal("99.00"), 5);
        String orderNo = String.valueOf(orderService.createOrder(8L, skuId, 1, "req-2").get("orderNo"));
        String payNo = String.valueOf(paymentService.createPayment(orderNo).get("payNo"));

        assertEquals("OK", paymentService.handleCallback(payNo, "ch-001", new BigDecimal("99.00"), "raw-1"));
        for (int i = 0; i < 9; i++) {
            assertEquals("DUPLICATE_OK",
                    paymentService.handleCallback(payNo, "ch-001", new BigDecimal("99.00"), "raw-" + (i + 2)));
        }
        assertEquals(20, ((Number) orderService.findOrder(orderNo).get("status")).intValue());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM payment WHERE status=2", Integer.class));
        assertEquals(10, paymentRepository.countCallbackLogs(payNo));
        assertEquals(4, stockRepository.available(skuId));
        assertEquals(0, stockRepository.locked(skuId));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM outbox_event WHERE event_type='OrderPaid'", Integer.class));
    }

    @Test
    void amountMismatchRejectedAndStateUnaffected() {
        long skuId = 1004L;
        seed(skuId, () -> new BigDecimal("50.00"), 5);
        String orderNo = String.valueOf(orderService.createOrder(9L, skuId, 1, "req-3").get("orderNo"));
        String payNo = String.valueOf(paymentService.createPayment(orderNo).get("payNo"));
        BizException ex = assertThrows(BizException.class,
                () -> paymentService.handleCallback(payNo, "ch-002", new BigDecimal("1.00"), "raw-bad"));
        assertEquals("2001", ex.code());
        assertEquals(10, ((Number) orderService.findOrder(orderNo).get("status")).intValue());
        assertEquals(4, stockRepository.available(skuId));
        assertEquals(1, stockRepository.locked(skuId));
    }

    @Test
    void paidOrderCannotBeCancelled() {
        long skuId = 1005L;
        seed(skuId, () -> new BigDecimal("10.00"), 5);
        String orderNo = String.valueOf(orderService.createOrder(10L, skuId, 1, "req-4").get("orderNo"));
        String payNo = String.valueOf(paymentService.createPayment(orderNo).get("payNo"));
        paymentService.handleCallback(payNo, "ch-003", new BigDecimal("10.00"), "raw-ok");
        BizException ex = assertThrows(BizException.class, () -> orderService.cancel(orderNo));
        assertEquals("2002", ex.code());
        assertEquals(20, ((Number) orderService.findOrder(orderNo).get("status")).intValue());
    }

    @Test
    void cancelReleasesReservedStock() {
        long skuId = 1006L;
        seed(skuId, () -> new BigDecimal("10.00"), 5);
        String orderNo = String.valueOf(orderService.createOrder(11L, skuId, 2, "req-5").get("orderNo"));
        assertEquals(3, stockRepository.available(skuId));
        assertEquals(2, stockRepository.locked(skuId));
        assertTrue(orderService.cancel(orderNo));
        assertFalse(orderService.cancel(orderNo));
        assertEquals(5, stockRepository.available(skuId));
        assertEquals(0, stockRepository.locked(skuId));
    }

    @Test
    void insufficientStockRejectedWithoutOrder() {
        long skuId = 1007L;
        seed(skuId, () -> new BigDecimal("10.00"), 1);
        BizException ex = assertThrows(BizException.class,
                () -> orderService.createOrder(12L, skuId, 2, "req-6"));
        assertEquals("2001", ex.code());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM `order`", Integer.class));
        assertEquals(1, stockRepository.available(skuId));
        assertEquals(0, stockRepository.locked(skuId));
    }

    @Test
    void cursorPaginationReturnsNextPage() {
        long skuId = 1008L;
        seed(skuId, () -> new BigDecimal("5.00"), 100);
        for (int i = 0; i < 25; i++) {
            orderService.createOrder(20L, skuId, 1, "page-req-" + i);
        }
        List<Map<String, Object>> first = orderService.page(20L, null, 10);
        assertEquals(10, first.size());
        long cursor = ((Number) first.get(first.size() - 1).get("id")).longValue();
        List<Map<String, Object>> second = orderService.page(20L, cursor, 10);
        assertEquals(10, second.size());
        assertNotNull(second.get(0).get("order_no"));
        assertFalse(first.get(0).get("order_no").equals(second.get(0).get("order_no")));
    }
}