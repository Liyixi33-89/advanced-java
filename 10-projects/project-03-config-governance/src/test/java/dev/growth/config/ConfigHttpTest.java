package dev.growth.config;

import dev.growth.config.application.ConfigService;
import dev.growth.config.application.BatchReleaseService;
import dev.growth.config.application.GrayReleaseService;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@WithMockUser(username = "alice")
class ConfigHttpTest {
    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ConfigService configService;
    @Autowired private BatchReleaseService batches;
    @Autowired private GrayReleaseService gray;

    @BeforeEach
    void clean() {
        for (String table : List.of("audit_log", "client_instance", "release_record", "config_snapshot",
                "config_version", "config_item", "draft_item", "app", "tenant_member")) {
            jdbc.execute("DELETE FROM " + table);
        }
        jdbc.update("INSERT INTO tenant_member(tenant,operator,role) VALUES (?,?,?), (?,?,?), (?,?,?)",
                "default", "alice", "OWNER", "default", "viewer", "VIEWER", "other", "bob", "OWNER");
    }

    @Test
    void savePublishPullFlowOverHttp() throws Exception {
        mockMvc.perform(post("/api/configs").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tenant\":\"default\",\"env\":\"prod\",\"appName\":\"http-app\",\"namespace\":\"public\"," +
                                "\"key\":\"k1\",\"value\":\"v1\",\"valueType\":\"STRING\",\"operator\":\"viewer\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("0"));
        assertEquals("alice", jdbc.queryForObject("SELECT updated_by FROM draft_item", String.class));
        mockMvc.perform(post("/api/configs/publish").with(csrf()).contentType(MediaType.APPLICATION_JSON)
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
                        post("/api/configs/listener").with(csrf()).contentType(MediaType.APPLICATION_JSON)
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

    @Test
    void viewerCanReadButCannotWriteOrManageMembers() throws Exception {
        publishedApp("default", "app", "alice");
        mockMvc.perform(get("/api/configs/pull").with(user("viewer")).param("appName", "app"))
                .andExpect(status().isOk());
        for (String endpoint : List.of("publish", "rollback", "gray", "batch", "clients/report")) {
            mockMvc.perform(post("/api/configs/" + endpoint).with(user("viewer")).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"appName\":\"app\",\"targetVersion\":1}"))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("2003"));
        }
        mockMvc.perform(post("/api/configs/tenants/members").with(user("viewer")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tenant\":\"default\",\"operator\":\"newuser\",\"role\":\"VIEWER\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/configs/tenants/members").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tenant\":\"default\",\"operator\":\"newuser\",\"role\":\"VIEWER\"}"))
                .andExpect(status().isOk());
        assertEquals("VIEWER", jdbc.queryForObject("SELECT role FROM tenant_member WHERE operator='newuser'", String.class));
    }

    @Test
    void listenerUsesStoredAppTenant() throws Exception {
        long appId = publishedApp("other", "app", "bob");
        mockMvc.perform(get("/api/configs/pull").param("tenant", "other").param("appName", "app"))
                .andExpect(status().isForbidden());
        var listen = post("/api/configs/listener").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"appId\":" + appId + ",\"md5\":{},\"waitMs\":500}");
        mockMvc.perform(listen).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("2003"));
        var result = mockMvc.perform(listen.with(user("bob")))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.request().asyncStarted())
                .andReturn();
        result.getAsyncResult(5000);
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch(result))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.changedKeys[0]").value("k"));
    }

    @Test
    void releaseChangesRequireStoredBatchOwnerAndCorrectType() throws Exception {
        long appId = publishedApp("other", "app", "bob");
        long batchId = ((Number) batches.startBatch(appId, 1, 3, "bob").get("releaseId")).longValue();
        mockMvc.perform(post("/api/configs/batch/{id}/advance", batchId).with(csrf()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/configs/batch/{id}/abort", batchId).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
        assertEquals("0/3", jdbc.queryForObject("SELECT target_value FROM release_record WHERE id=?", String.class, batchId));
        assertEquals("RELEASING", jdbc.queryForObject("SELECT status FROM release_record WHERE id=?", String.class, batchId));
        mockMvc.perform(post("/api/configs/batch/{id}/advance", batchId).with(user("bob")).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.released").value(1));
        long grayId = gray.createGray(appId, 1, "ALL", "", "bob");
        mockMvc.perform(post("/api/configs/batch/{id}/abort", grayId).with(user("bob")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isNotFound());
        assertEquals("RELEASING", jdbc.queryForObject("SELECT status FROM release_record WHERE id=?", String.class, grayId));
    }

    private long publishedApp(String tenant, String app, String actor) {
        configService.saveDraft(tenant, "prod", app, "public", "k", "v", "STRING", actor);
        configService.publish(tenant, "prod", app, "public", actor);
        return configService.appId(tenant, "prod", app, "public");
    }
}
