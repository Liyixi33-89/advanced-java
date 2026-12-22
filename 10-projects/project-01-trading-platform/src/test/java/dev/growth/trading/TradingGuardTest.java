package dev.growth.trading;

import dev.growth.trading.common.BizException;
import dev.growth.trading.common.CircuitBreaker;
import dev.growth.trading.common.MetricsRegistry;
import dev.growth.trading.common.OrderGuard;
import dev.growth.trading.common.RateLimiter;
import dev.growth.trading.application.OrderService;
import dev.growth.trading.domain.SkuRepository;
import dev.growth.trading.domain.StockRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
class TradingGuardTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private SkuRepository skuRepository;
    @Autowired private StockRepository stockRepository;
    @Autowired private OrderService orderService;
    @Autowired private OrderGuard orderGuard;
    @Autowired private RateLimiter rateLimiter;
    @Autowired private MetricsRegistry metrics;

    @BeforeEach
    void clean() {
        for (String table : List.of("recon_diff", "order_notification", "consumed_event", "idempotent_record",
                "outbox_event", "payment_callback_log", "payment", "stock_reserve", "order_item", "`order`",
                "stock", "sku", "product", "cart_item")) {
            jdbc.execute("DELETE FROM " + table);
        }
        orderGuard.reset();
        rateLimiter.reset();
        metrics.reset();
    }

    @Test
    void rateLimiterRejectsAfterCapacityExhaustedAndRefills() {
        // 桶容量 = permitsPerSecond；连续调用超过容量后应被拒绝
        int limit = 5;
        for (int i = 0; i < limit; i++) {
            assertTrue(rateLimiter.tryAcquire("test.bucket", limit), "within capacity");
        }
        assertFalse(rateLimiter.tryAcquire("test.bucket", limit), "over capacity rejected");
        // 等待令牌补充（速率 5/s → 约 300ms 补 1 个）
        try {
            Thread.sleep(300);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        assertTrue(rateLimiter.tryAcquire("test.bucket", limit), "refilled after wait");
    }

    @Test
    void rateLimiterCanBeDisabled() throws Exception {
        RateLimiter disabled = new RateLimiter(false, 1);
        for (int i = 0; i < 50; i++) {
            assertTrue(disabled.tryAcquire("any", 1));
        }
        assertFalse(disabled.isEnabled());
    }

    @Test
    void circuitBreakerOpensAfterFailureRateExceeded() {
        CircuitBreaker breaker = new CircuitBreaker(10, 5, 0.5, 200, 2, 1);
        for (int i = 0; i < 3; i++) {
            breaker.recordSuccess();
            breaker.recordFailure();
        }
        assertEquals(CircuitBreaker.State.OPEN, breaker.state());
        assertFalse(breaker.tryAcquire(), "open rejects");
    }

    @Test
    void circuitBreakerHalfOpenProbeSuccessCloses() throws Exception {
        CircuitBreaker breaker = new CircuitBreaker(4, 2, 0.5, 100, 2, 1);
        breaker.recordFailure();
        breaker.recordFailure();
        assertEquals(CircuitBreaker.State.OPEN, breaker.state());
        Thread.sleep(150);
        assertEquals(CircuitBreaker.State.HALF_OPEN, breaker.state());
        assertTrue(breaker.tryAcquire());
        breaker.recordSuccess();
        assertEquals(CircuitBreaker.State.CLOSED, breaker.state());
        assertTrue(breaker.tryAcquire());
    }

    @Test
    void circuitBreakerHalfOpenProbeFailureReopens() throws Exception {
        CircuitBreaker breaker = new CircuitBreaker(4, 2, 0.5, 100, 2, 1);
        breaker.recordFailure();
        breaker.recordFailure();
        Thread.sleep(150);
        assertTrue(breaker.tryAcquire());
        breaker.recordFailure();
        assertEquals(CircuitBreaker.State.OPEN, breaker.state());
        assertFalse(breaker.tryAcquire());
    }

    @Test
    void halfOpenLimitsProbeConcurrency() throws Exception {
        CircuitBreaker breaker = new CircuitBreaker(4, 2, 0.5, 100, 1, 1);
        breaker.recordFailure();
        breaker.recordFailure();
        Thread.sleep(150);
        assertTrue(breaker.tryAcquire());
        assertFalse(breaker.tryAcquire(), "only maxHalfOpenCalls probes allowed");
    }

    @Test
    void orderGuardReportsRateLimitedBeforeCircuit() {
        RateLimiter tight = new RateLimiter(true, 1);
        MetricsRegistry localMetrics = new MetricsRegistry();
        OrderGuard guard = new OrderGuard(tight, localMetrics, 1);
        assertNull(guard.check(), "first allowed");
        assertEquals("RATE_LIMITED", guard.check());
        assertEquals(1, localMetrics.count("order.rate_limited"));
    }

    @Test
    void orderGuardReturnsCircuitOpenWhenBreakerOpen() {
        RateLimiter localLimiter = new RateLimiter(false, 1000);
        MetricsRegistry localMetrics = new MetricsRegistry();
        OrderGuard guard = new OrderGuard(localLimiter, localMetrics, 1000);
        for (int i = 0; i < 10; i++) {
            guard.onFailure();
        }
        assertEquals(CircuitBreaker.State.OPEN, guard.state());
        assertEquals("CIRCUIT_OPEN", guard.check());
        assertEquals(1, localMetrics.count("order.circuit_open"));
    }

    @Test
    void orderCreationSuccessDoesNotTripBreaker() {
        jdbc.update("INSERT INTO product(id, name, status) VALUES (1, 'demo', 1)");
        skuRepository.insert(1L, 9001L, "sku-guard", "{}", new BigDecimal("10.00"));
        stockRepository.ensureStock(9001L, 100);
        orderGuard.reset();
        metrics.reset();
        for (int i = 0; i < 3; i++) {
            assertNotNull(orderService.createOrder(1L + i, 9001L, 1, "guard-" + i));
        }
        assertEquals(CircuitBreaker.State.CLOSED, orderGuard.state());
        assertEquals(0, metrics.count("order.circuit_open"));
    }

    @Test
    void metricsRegistryCountsAndObserves() {
        metrics.inc("a");
        metrics.add("b", 3);
        metrics.observeLatency("GET /api/health", 7);
        assertEquals(1, metrics.count("a"));
        assertEquals(3, metrics.count("b"));
        assertTrue(metrics.snapshot().toString().contains("latencyHistograms"));
        metrics.reset();
        assertEquals(0, metrics.count("a"));
    }

    @Test
    void bizRejectionDoesNotRecordFailure() {
        jdbc.update("INSERT INTO product(id, name, status) VALUES (1, 'demo', 1)");
        skuRepository.insert(1L, 9002L, "sku-guard-2", "{}", new BigDecimal("10.00"));
        stockRepository.ensureStock(9002L, 1);
        try {
            orderService.createOrder(2L, 9002L, 5, "guard-out-of-stock");
        } catch (BizException e) {
            assertEquals("2001", e.code());
        }
        assertEquals(CircuitBreaker.State.CLOSED, orderGuard.state());
    }
}