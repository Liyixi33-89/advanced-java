package dev.growth.config;

import dev.growth.config.application.ConfigService;
import dev.growth.config.application.LongPollingService;
import dev.growth.config.common.ConfigMetrics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * C-P3 可观测性：长轮询活跃数、唤醒/超时计数、发布计数、Redis 降级计数、/metrics 接口。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@WithMockUser(username = "alice")
class ConfigCp3MetricsTest {
    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ConfigService configService;
    @Autowired private LongPollingService longPollingService;
    @Autowired private ConfigMetrics metrics;

    @BeforeEach
    void clean() {
        for (String table : List.of("audit_log", "client_instance", "release_record", "config_snapshot",
                "config_version", "config_item", "draft_item", "app", "tenant_member")) {
            jdbc.execute("DELETE FROM " + table);
        }
        jdbc.update("INSERT INTO tenant_member(tenant,operator,role) VALUES (?,?,?)", "default", "alice", "OWNER");
        metrics.reset();
    }

    @Test
    void longPollWokeByPublishCountsMetrics() throws Exception {
        configService.saveDraft("default", "prod", "metrics-app", "public", "k", "v1", "STRING", "alice");
        configService.publish("default", "prod", "metrics-app", "public", "alice");
        long appId = configService.appId("default", "prod", "metrics-app", "public");
        jdbc.execute("DELETE FROM config_item");

        // 挂起 5 秒，1 秒后发布变更唤醒
        CompletableFuture<Map<String, Object>> future = longPollingService.listenAsync(appId, Map.of(), 5_000);
        assertEquals(1, metrics.activeLongPolls(), "one listener pending");
        configService.saveDraft("default", "prod", "metrics-app", "public", "k", "v2", "STRING", "alice");
        configService.publish("default", "prod", "metrics-app", "public", "alice");
        Map<String, Object> result = future.get(3, TimeUnit.SECONDS);
        assertTrue(((List<?>) result.get("changedKeys")).contains("k"));
        assertEquals(0, metrics.activeLongPolls());
        assertEquals(1, metrics.count("longpoll.started"));
        assertEquals(1, metrics.count("longpoll.woke"));
        assertEquals(0, metrics.count("longpoll.timeout"));
    }

    @Test
    void longPollTimeoutCountsMetrics() throws Exception {
        configService.saveDraft("default", "prod", "metrics-timeout-app", "public", "k", "v1", "STRING", "alice");
        configService.publish("default", "prod", "metrics-timeout-app", "public", "alice");
        long appId = configService.appId("default", "prod", "metrics-timeout-app", "public");
        jdbc.execute("DELETE FROM config_item");

        CompletableFuture<Map<String, Object>> future = longPollingService.listenAsync(appId, Map.of(), 300);
        Map<String, Object> result = future.get(3, TimeUnit.SECONDS);
        assertTrue(((List<?>) result.get("changedKeys")).isEmpty());
        assertEquals(1, metrics.count("longpoll.timeout"));
        assertEquals(0, metrics.activeLongPolls());
    }

    @Test
    void concurrentLongPollsAreAllTracked() throws Exception {
        configService.saveDraft("default", "prod", "metrics-concurrent", "public", "k", "v1", "STRING", "alice");
        configService.publish("default", "prod", "metrics-concurrent", "public", "alice");
        long appId = configService.appId("default", "prod", "metrics-concurrent", "public");
        jdbc.execute("DELETE FROM config_item");

        int n = 50;
        List<CompletableFuture<Map<String, Object>>> futures = new java.util.ArrayList<>();
        for (int i = 0; i < n; i++) {
            futures.add(longPollingService.listenAsync(appId, Map.of(), 5_000));
        }
        assertEquals(n, metrics.activeLongPolls(), "all long polls counted as active");
        assertEquals(n, metrics.count("longpoll.started"));

        configService.saveDraft("default", "prod", "metrics-concurrent", "public", "k", "v2", "STRING", "alice");
        configService.publish("default", "prod", "metrics-concurrent", "public", "alice");
        for (CompletableFuture<Map<String, Object>> future : futures) {
            future.get(3, TimeUnit.SECONDS);
        }
        assertEquals(0, metrics.activeLongPolls(), "all woken listeners released");
        assertEquals(n, metrics.count("longpoll.woke"), "all woken");
    }

    @Test
    void metricsEndpointExposesSnapshot() throws Exception {
        configService.saveDraft("default", "prod", "metrics-http", "public", "k", "v1", "STRING", "alice");
        mockMvc.perform(post("/api/configs/publish").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tenant\":\"default\",\"env\":\"prod\",\"appName\":\"metrics-http\",\"namespace\":\"public\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/configs/metrics"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.activeLongPolls").value(0))
                .andExpect(jsonPath("$.data.counters['publish.count']").value(1));
    }
}