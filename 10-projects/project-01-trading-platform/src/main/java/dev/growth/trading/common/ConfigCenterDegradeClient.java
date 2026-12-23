package dev.growth.trading.common;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * C-P2 集成：把降级开关接入配置中心（配置项目 C-P1 的 /api/configs/pull）。
 * 最小轮询模型：定时（或手动 refresh）从配置中心拉取配置键 degrade.{name}=true/false，写入本地 DegradeSwitch；
 * - 配置中心不可达时保留上一次生效值（fail-safe：不会因为配置中心挂了把所有功能打开/关闭）；
 * - 不引入配置中心客户端依赖，仅用 JDK HttpClient。
 */
@Component
public class ConfigCenterDegradeClient {
    private static final Logger log = LoggerFactory.getLogger(ConfigCenterDegradeClient.class);
    private static final String DEGRADE_PREFIX = "degrade.";

    private final DegradeSwitch degradeSwitch;
    private final MetricsRegistry metrics;
    private final boolean enabled;
    private final String baseUrl;
    private final String appName;
    private final String env;
    private final String tenant;
    private final String namespace;
    private final String authorization;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private final ObjectMapper json = new ObjectMapper();
    private volatile long lastSuccessAt;
    private volatile String lastError = "";

    public ConfigCenterDegradeClient(DegradeSwitch degradeSwitch, MetricsRegistry metrics,
                                     @Value("${trading.config-center.enabled:false}") boolean enabled,
                                     @Value("${trading.config-center.base-url:http://127.0.0.1:8081}") String baseUrl,
                                     @Value("${trading.config-center.app-name:trading-platform}") String appName,
                                     @Value("${trading.config-center.env:prod}") String env,
                                     @Value("${trading.config-center.tenant:default}") String tenant,
                                     @Value("${trading.config-center.namespace:public}") String namespace,
                                     @Value("${trading.config-center.username:}") String username,
                                     @Value("${trading.config-center.password:}") String password) {
        this.degradeSwitch = degradeSwitch;
        this.metrics = metrics;
        this.enabled = enabled;
        this.baseUrl = enabled ? validateBaseUrl(baseUrl) : baseUrl;
        this.appName = appName;
        this.env = env;
        this.tenant = tenant;
        this.namespace = namespace;
        if (enabled && (username == null || !username.matches("[a-z0-9][a-z0-9_-]{0,63}")
                || password == null || password.isBlank())) {
            throw new IllegalArgumentException("Enabled config-center client requires a valid username and password");
        }
        this.authorization = enabled ? "Basic " + Base64.getEncoder()
                .encodeToString((username + ":" + password).getBytes(StandardCharsets.UTF_8)) : null;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public long lastSuccessAt() {
        return lastSuccessAt;
    }

    public String lastError() {
        return lastError;
    }

    /** 拉取并应用到本地降级开关；返回应用了多少个 key（失败返回 -1，保留旧值）。 */
    public int refresh() {
        if (!enabled) {
            return 0;
        }
        try {
            String url = baseUrl + "/api/configs/pull?appName=" + enc(appName) + "&env=" + enc(env)
                    + "&tenant=" + enc(tenant) + "&namespace=" + enc(namespace);
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(3)).header("Authorization", authorization).GET().build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                lastError = "http " + response.statusCode();
                metrics.inc("degrade.config.pull_failed");
                return -1;
            }
            JsonNode root = json.readTree(response.body());
            JsonNode values = root == null ? null : root.path("data").path("values");
            if (root == null || !"0".equals(root.path("code").asText()) || !values.isObject()) {
                lastError = "invalid config-center response";
                metrics.inc("degrade.config.pull_failed");
                return -1;
            }
            int applied = 0;
            var fields = values.fields();
            while (fields.hasNext()) {
                var entry = fields.next();
                String key = entry.getKey();
                if (key.startsWith(DEGRADE_PREFIX)) {
                    String name = key.substring(DEGRADE_PREFIX.length());
                    boolean degraded = "true".equalsIgnoreCase(entry.getValue().asText("").trim());
                    degradeSwitch.set(name, degraded);
                    applied++;
                }
            }
            lastSuccessAt = System.currentTimeMillis();
            lastError = "";
            metrics.add("degrade.config.applied", applied);
            return applied;
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            lastError = e.getClass().getSimpleName();
            metrics.inc("degrade.config.pull_failed");
            log.warn("config center pull failed (keep last degrade values): {}", lastError);
            return -1;
        }
    }

    /** 当前降级视图（配置中心来源 + 上次成功时间）。 */
    public Map<String, Object> status() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", enabled);
        out.put("baseUrl", enabled ? baseUrl : "");
        out.put("appName", appName);
        out.put("lastSuccessAt", lastSuccessAt);
        out.put("lastError", lastError);
        out.put("switches", degradeSwitch.snapshot());
        return out;
    }

    private static String enc(String value) {
        return java.net.URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String validateBaseUrl(String value) {
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid config-center base URL");
        }
        String host = uri.getHost();
        boolean loopback = "127.0.0.1".equals(host) || "[::1]".equals(host);
        if (host == null || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
                || !("https".equalsIgnoreCase(uri.getScheme()) || (loopback && "http".equalsIgnoreCase(uri.getScheme())))) {
            throw new IllegalArgumentException("Config-center URL requires HTTPS (HTTP only on loopback) and no embedded credentials, query or fragment");
        }
        return value.replaceFirst("/+$", "");
    }
}
