package dev.growth.config;

import dev.growth.config.application.ConfigService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ConfigHttpTest {
    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ConfigService configService;

    @BeforeEach
    void clean() {
        for (String table : List.of("audit_log", "client_instance", "release_record", "config_snapshot",
                "config_version", "config_item", "draft_item", "app")) {
            jdbc.execute("DELETE FROM " + table);
        }
    }

    @Test
    void savePublishPullFlowOverHttp() throws Exception {
        mockMvc.perform(post("/api/configs").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tenant\":\"default\",\"env\":\"prod\",\"appName\":\"http-app\",\"namespace\":\"public\"," +
                                "\"key\":\"k1\",\"value\":\"v1\",\"valueType\":\"STRING\",\"operator\":\"alice\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("0"));
        mockMvc.perform(post("/api/configs/publish").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tenant\":\"default\",\"env\":\"prod\",\"appName\":\"http-app\",\"namespace\":\"public\",\"operator\":\"alice\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(1));
        mockMvc.perform(get("/api/configs/pull").param("appName", "http-app")
                        .param("env", "prod").param("tenant", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.values.k1").value("v1"));
    }

    @Test
    void pullUnknownAppReturns404() throws Exception {
        mockMvc.perform(get("/api/configs/pull").param("appName", "missing-app"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("2001"));
    }

    @Test
    void listenerReturnsChangedWhenNoneMd5() throws Exception {
        configService.saveDraft("default", "prod", "listen-app", "public", "k1", "v1", "STRING", "op");
        configService.publish("default", "prod", "listen-app", "public", "op");
        // DeferredResult 非阻塞长轮询：MockMvc 需要 asyncDispatch 获取最终响应
        org.springframework.test.web.servlet.MvcResult async = mockMvc.perform(
                        post("/api/configs/listener").contentType(MediaType.APPLICATION_JSON)
                                .content("{\"appName\":\"listen-app\",\"tenant\":\"default\",\"env\":\"prod\"," +
                                        "\"namespace\":\"public\",\"md5\":{},\"waitMs\":500}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.request().asyncStarted())
                .andReturn();
        async.getAsyncResult(5000);
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch(async))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.changedKeys[0]").value("k1"));
    }

    @Test
    void versionsAndDiffOverHttp() throws Exception {
        configService.saveDraft("default", "prod", "diff-app", "public", "k", "a", "STRING", "op");
        configService.publish("default", "prod", "diff-app", "public", "op");
        configService.saveDraft("default", "prod", "diff-app", "public", "k", "b", "STRING", "op");
        configService.publish("default", "prod", "diff-app", "public", "op");
        mockMvc.perform(get("/api/configs/versions").param("appName", "diff-app"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2));
        mockMvc.perform(get("/api/configs/diff").param("appName", "diff-app")
                        .param("from", "1").param("to", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.changed[0].from").value("a"))
                .andExpect(jsonPath("$.data.changed[0].to").value("b"));
    }
}