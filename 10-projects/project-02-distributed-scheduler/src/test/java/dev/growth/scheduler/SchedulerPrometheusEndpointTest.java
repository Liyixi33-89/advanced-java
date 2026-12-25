package dev.growth.scheduler;

import dev.growth.scheduler.common.SchedulerMetrics;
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
 * 调度 Prometheus 端点验证（E27）：
 * - 业务指标经 SchedulerMetrics 桥接 Micrometer → /actuator/prometheus；
 * - 需要 @AutoConfigureObservability（Spring Boot 3 测试默认禁用 observations 导出）。
 */
@SpringBootTest
@AutoConfigureMockMvc
@AutoConfigureObservability
@ActiveProfiles("test")
class SchedulerPrometheusEndpointTest {
    @Autowired private MockMvc mockMvc;
    @Autowired private SchedulerMetrics metrics;

    @Test
    void prometheusEndpointExposesSchedulerMetrics() throws Exception {
        metrics.inc("worker.success");
        metrics.inc("cron.triggered");
        String body = mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertTrue(body.contains("jvm_memory_used_bytes"), "JVM metric present");
        assertTrue(body.contains("application=\"distributed-scheduler\""), "common tag applied");
        assertTrue(body.contains("worker_success_total"), "custom worker counter exposed");
        assertTrue(body.contains("cron_triggered_total"), "custom cron counter exposed");
        assertTrue(body.contains("hikaricp_connections"), "HikariCP binder exposed");
    }
}