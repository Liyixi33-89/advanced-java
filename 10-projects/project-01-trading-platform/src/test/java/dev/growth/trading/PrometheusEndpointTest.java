package dev.growth.trading;

import dev.growth.trading.common.MetricsRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Prometheus 端点验证：/actuator/prometheus 返回 Prometheus 文本格式指标，
 * 包含 JVM 指标、HikariCP 连接池指标，以及业务自定义指标（MetricsRegistry 经 Micrometer 桥接后点号转下划线）。
 *
 * 注意：Spring Boot 3 在测试中默认禁用 observability 导出
 * （ObservabilityContextCustomizerFactory 注入 management.defaults.metrics.export.enabled=false），
 * 必须加 @AutoConfigureObservability 才会装配 PrometheusMeterRegistry 与 /actuator/prometheus 端点。
 */
@SpringBootTest
@AutoConfigureMockMvc
@AutoConfigureObservability
@ActiveProfiles("test")
class PrometheusEndpointTest {
    @Autowired private MockMvc mockMvc;
    @Autowired private MetricsRegistry metricsRegistry;

    @Test
    void prometheusEndpointExposesBusinessAndJvmMetrics() throws Exception {
        metricsRegistry.inc("e26.prometheus.verify");
        String body = mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        // Prometheus exposition format 特征：# HELP / # TYPE 行
        assertTrue(body.contains("# HELP jvm_memory_used_bytes"), "JVM memory metric must be present");
        assertTrue(body.contains("# TYPE jvm_memory_used_bytes gauge"), "metric type line present");
        assertTrue(body.contains("application=\"trading-platform\""), "common tag application applied");
        // 自动装配指标：HikariCP 连接池（证明 PrometheusMeterRegistry 与 Micrometer binder 生效）
        assertTrue(body.contains("hikaricp_connections"), "HikariCP pool metrics exposed");
        // 业务指标：MetricsRegistry.inc 经 Micrometer 桥接 → 点号转下划线
        assertTrue(body.contains("e26_prometheus_verify"), "custom business counter exposed via bridge");
    }
}