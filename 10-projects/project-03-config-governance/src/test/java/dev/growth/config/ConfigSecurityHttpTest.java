package dev.growth.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.growth.config.application.BatchReleaseService;
import dev.growth.config.application.ClientInstanceService;
import dev.growth.config.application.ConfigService;
import dev.growth.config.application.GrayReleaseService;
import dev.growth.config.application.LongPollingService;
import dev.growth.config.application.TenantGuard;
import dev.growth.config.common.ConfigSecurity;
import dev.growth.config.domain.ConfigRepository;
import dev.growth.config.interfaces.ConfigController;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;
import java.util.UUID;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real Spring Security filters and credentials; domain/SQL coverage is in ConfigHttpTest. */
@WebMvcTest(ConfigController.class)
@Import(ConfigSecurity.class)
class ConfigSecurityHttpTest {
    private static final String TEST_PASSWORD = UUID.randomUUID().toString();
    private static final String TEST_HASH = new BCryptPasswordEncoder().encode(TEST_PASSWORD);

    @DynamicPropertySource
    static void testAccount(DynamicPropertyRegistry registry) {
        registry.add("config.auth.users.alice", () -> TEST_HASH);
    }

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @MockBean private ConfigService configs;
    @MockBean private LongPollingService polling;
    @MockBean private GrayReleaseService gray;
    @MockBean private BatchReleaseService batch;
    @MockBean private ClientInstanceService clients;
    @MockBean private TenantGuard membership;
    @MockBean private ConfigRepository repository;
    @MockBean private dev.growth.config.common.ConfigMetrics metrics;

    @Test
    void anonymousAndInvalidCredentialsAreRejectedBeforeDomainAccess() throws Exception {
        mvc.perform(get("/api/configs/pull").param("appName", "demo")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/configs/pull").param("appName", "demo").with(httpBasic("alice", "incorrect")))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(configs, membership);
    }

    @Test
    void postRequiresCsrfAndUsesAuthenticatedName() throws Exception {
        String payload = "{\"appName\":\"demo\",\"operator\":\"other\"}";
        mvc.perform(post("/api/configs/publish").with(httpBasic("alice", TEST_PASSWORD))
                        .contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isForbidden());
        verifyNoInteractions(configs, membership);

        var issued = mvc.perform(get("/api/configs/csrf").with(httpBasic("alice", TEST_PASSWORD)))
                .andExpect(status().isOk()).andReturn();
        var csrf = json.readTree(issued.getResponse().getContentAsString()).get("data");
        var session = (MockHttpSession) issued.getRequest().getSession(false);
        var header = csrf.get("headerName").asText();
        var token = csrf.get("token").asText();

        mvc.perform(post("/api/configs/publish").session(session).header(header, token)
                        .contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isUnauthorized());
        when(configs.publish("default", "prod", "demo", "public", "alice")).thenReturn(Map.of("version", 1));
        mvc.perform(post("/api/configs/publish").session(session).header(header, token)
                        .with(httpBasic("alice", TEST_PASSWORD)).contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isOk());
        verify(membership).requireWrite("default", "alice");
        verify(configs).publish("default", "prod", "demo", "public", "alice");
    }
}
