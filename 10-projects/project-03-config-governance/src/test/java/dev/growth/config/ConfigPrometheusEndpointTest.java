package dev.growth.config;

import dev.growth.config.common.ConfigMetrics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 配置中心 Prometheus 端点验证（E27）：
 * - 业务指标经 ConfigMetrics 桥接 Micrometer → /actuator/prometheus；
 * - 指标名中 `.` 被 Micrometer 保留（Counter.builder("longpoll.woke") → longpoll_woke_total）。
 *
 * 注意：Spring Boot 3 测试默认禁用 observability 导出 → 必须 @AutoConfigureObservability。
 */
@SpringBootTest
@AutoConfigureMockMvc
@AutoConfigureObservability
@ActiveProfiles("test")
@WithMockUser(username = "alice")
class ConfigPrometheusEndpointTest {
    @Autowired private MockMvc mockMvc;
    @Autowired private ConfigMetrics metrics;

    @Test
    void prometheusEndpointExposesConfigMetrics() throws Exception {
        metrics.inc("longpoll.catch_up");
        metrics.longPollStarted();
        metrics.longPollWoke();
        String body = mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertTrue(body.contains("jvm_memory_used_bytes"), "JVM metric present");
        assertTrue(body.contains("application=\"config-governance\""), "common tag applied");
        assertTrue(body.contains("longpoll_catch_up_total"), "custom counter exposed");
        assertTrue(body.contains("config_longpoll_active"), "gauge exposed");
        assertTrue(body.contains("hikaricp_connections"), "HikariCP binder exposed");
    }
}