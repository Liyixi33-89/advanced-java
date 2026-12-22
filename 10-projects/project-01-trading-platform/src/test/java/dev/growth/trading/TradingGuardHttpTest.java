package dev.growth.trading;

import dev.growth.trading.common.OrderGuard;
import dev.growth.trading.common.RateLimiter;
import dev.growth.trading.common.MetricsRegistry;
import dev.growth.trading.domain.SkuRepository;
import dev.growth.trading.domain.StockRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {"trading.rate-limit.order-permits-per-second=2"})
class TradingGuardHttpTest {
    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private SkuRepository skuRepository;
    @Autowired private StockRepository stockRepository;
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
        jdbc.update("INSERT INTO product(id, name, status) VALUES (1, 'demo', 1)");
        skuRepository.insert(1L, 9101L, "sku-http", "{}", new BigDecimal("10.00"));
        stockRepository.ensureStock(9101L, 100);
        orderGuard.reset();
        rateLimiter.reset();
        metrics.reset();
    }

    @Test
    void rateLimitedOrderReturns429AndIsCounted() throws Exception {
        String body = "{\"userId\":1,\"skuId\":9101,\"quantity\":1,\"requestId\":\"http-";
        mockMvc.perform(post("/api/orders").contentType(MediaType.APPLICATION_JSON).content(body + "1\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/orders").contentType(MediaType.APPLICATION_JSON).content(body + "2\"}"))
                .andExpect(status().isOk());
        MvcResult limited = mockMvc.perform(post("/api/orders").contentType(MediaType.APPLICATION_JSON)
                        .content(body + "3\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("X-Trace-Id"))
                .andExpect(jsonPath("$.code").value("4291"))
                .andReturn();
        String limitedBody = new String(limited.getResponse().getContentAsByteArray(),
                java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(limitedBody.contains("请求过于频繁"), "body=" + limitedBody);
        assertEquals(1, metrics.count("order.rate_limited"));
    }

    @Test
    void openCircuitReturns503() throws Exception {
        // 用宽松限流 + 触发熔断：直接对新 OrderGuard 做失败记录不现实，改为通过同一 bean 的 breaker
        for (int i = 0; i < 10; i++) {
            orderGuard.onFailure();
        }
        rateLimiter.reset();
        mockMvc.perform(post("/api/orders").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":2,\"skuId\":9101,\"quantity\":1,\"requestId\":\"circuit-1\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("5031"));
    }

    @Test
    void metricsAndHealthEndpointsExposeState() throws Exception {
        mockMvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("UP"))
                .andExpect(jsonPath("$.data.circuitBreaker").value("CLOSED"));
        MvcResult result = mockMvc.perform(get("/api/metrics"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.circuitBreaker").value("CLOSED"))
                .andExpect(jsonPath("$.data.counters").exists())
                .andExpect(jsonPath("$.data.latencyHistograms").exists())
                .andReturn();
        assertTrue(result.getResponse().getContentAsString().contains("http.requests.total"));
    }
}