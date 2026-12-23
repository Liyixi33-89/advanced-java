package dev.growth.trading;

import com.sun.net.httpserver.HttpServer;
import dev.growth.trading.common.ConfigCenterDegradeClient;
import dev.growth.trading.common.DegradeSwitch;
import dev.growth.trading.common.MetricsRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * C-P2 集成：降级开关接入配置中心（/api/configs/pull）。
 * 用 JDK 内置 HttpServer 模拟配置中心，验证：
 * 1. degrade.{name}=true 被应用到本地开关；
 * 2. 配置中心不可达时保留上次生效值（fail-safe）；
 * 3. 拉取失败计数。
 */
class ConfigCenterDegradeClientTest {
    private HttpServer server;
    private final String credential = UUID.randomUUID().toString();

    private ConfigCenterDegradeClient client(DegradeSwitch switches, MetricsRegistry metrics, boolean enabled,
                                              String baseUrl) {
        return new ConfigCenterDegradeClient(switches, metrics, enabled, baseUrl,
                "trading-platform", "prod", "default", "public", "viewer", credential);
    }

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void refreshAppliesDegradeKeysFromConfigCenter() throws Exception {
        AtomicReference<String> body = new AtomicReference<>(
                "{\"code\":\"0\",\"data\":{\"values\":{\"degrade.product.list\":\"true\"," +
                        "\"degrade.recommend\":\"false\",\"order.timeout\":\"30\"}}}");
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicReference<String> query = new AtomicReference<>();
        AtomicInteger decision = new AtomicInteger(200);
        String expectedAuth = "Basic " + Base64.getEncoder()
                .encodeToString(("viewer:" + credential).getBytes(StandardCharsets.UTF_8));
        server.createContext("/api/configs/pull", exchange -> {
            query.set(exchange.getRequestURI().getRawQuery());
            int status = expectedAuth.equals(exchange.getRequestHeaders().getFirst("Authorization"))
                    && "GET".equals(exchange.getRequestMethod()) ? decision.get() : 401;
            if (status != 200) {
                exchange.sendResponseHeaders(status, -1);
                exchange.close();
                return;
            }
            byte[] bytes = body.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.start();
        int port = server.getAddress().getPort();

        DegradeSwitch degradeSwitch = new DegradeSwitch();
        MetricsRegistry metrics = new MetricsRegistry();
        ConfigCenterDegradeClient client = client(degradeSwitch, metrics, true, "http://127.0.0.1:" + port);
        int applied = client.refresh();
        assertEquals(2, applied, "only degrade.* keys applied");
        assertTrue(degradeSwitch.isDegraded("product.list"));
        assertFalse(degradeSwitch.isDegraded("recommend"));
        assertFalse(degradeSwitch.snapshot().containsKey("order.timeout"), "non-degrade key ignored");
        assertTrue(client.lastSuccessAt() > 0);
        assertEquals("", client.lastError());
        assertEquals("appName=trading-platform&env=prod&tenant=default&namespace=public", query.get());

        // 配置中心切换为 false → 刷新后开关关闭
        body.set("{\"code\":\"0\",\"data\":{\"values\":{\"degrade.product.list\":\"false\"}}}");
        long lastSuccess = client.lastSuccessAt();
        for (int status : new int[]{401, 403}) {
            decision.set(status);
            assertEquals(-1, client.refresh());
            assertEquals("http " + status, client.lastError());
            assertEquals(lastSuccess, client.lastSuccessAt());
            assertTrue(degradeSwitch.isDegraded("product.list"));
        }
        assertEquals(2, metrics.count("degrade.config.pull_failed"));
        assertFalse(client.status().toString().contains(credential));
        decision.set(200);
        assertEquals(1, client.refresh());
        assertFalse(degradeSwitch.isDegraded("product.list"));
    }

    @Test
    void unreachableConfigCenterKeepsLastDegradeValues() {
        DegradeSwitch degradeSwitch = new DegradeSwitch();
        degradeSwitch.set("product.list", true);
        MetricsRegistry metrics = new MetricsRegistry();
        // 指向未监听端口
        ConfigCenterDegradeClient client = client(degradeSwitch, metrics, true, "http://127.0.0.1:1");
        int applied = client.refresh();
        assertEquals(-1, applied);
        assertTrue(degradeSwitch.isDegraded("product.list"), "fail-safe: keep last value");
        assertEquals(1, metrics.count("degrade.config.pull_failed"));
        assertFalse(client.lastError().isEmpty());
    }

    @Test
    void disabledClientDoesNotCallConfigCenter() {
        DegradeSwitch degradeSwitch = new DegradeSwitch();
        MetricsRegistry metrics = new MetricsRegistry();
        ConfigCenterDegradeClient client = new ConfigCenterDegradeClient(degradeSwitch, metrics, false,
                "http://127.0.0.1:1", "trading-platform", "prod", "default", "public", "", "");
        assertEquals(0, client.refresh());
        assertFalse(client.isEnabled());
        assertFalse(degradeSwitch.isDegraded("product.list"));
    }

    @Test
    void rejectsMissingCredentialsAndInsecureOrCredentialBearingEndpoints() {
        var switches = new DegradeSwitch();
        var metrics = new MetricsRegistry();
        assertThrows(IllegalArgumentException.class, () -> new ConfigCenterDegradeClient(switches, metrics, true,
                "https://config.example", "trading-platform", "prod", "default", "public", "viewer", ""));
        assertThrows(IllegalArgumentException.class, () -> client(switches, metrics, true, "http://config.example"));
        assertThrows(IllegalArgumentException.class, () -> client(switches, metrics, true, "https://viewer@config.example"));
    }

    @Test
    void doesNotFollowRedirects() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicInteger redirected = new AtomicInteger();
        server.createContext("/api/configs/pull", exchange -> {
            exchange.getResponseHeaders().set("Location", "/redirected");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/redirected", exchange -> {
            redirected.incrementAndGet();
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        server.start();
        var client = client(new DegradeSwitch(), new MetricsRegistry(), true,
                "http://127.0.0.1:" + server.getAddress().getPort());
        assertEquals(-1, client.refresh());
        assertEquals("http 302", client.lastError());
        assertEquals(0, redirected.get());
    }
}
