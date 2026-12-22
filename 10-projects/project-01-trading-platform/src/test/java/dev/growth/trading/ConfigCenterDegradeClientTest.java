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
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
        server.createContext("/api/configs/pull", exchange -> {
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
        ConfigCenterDegradeClient client = new ConfigCenterDegradeClient(degradeSwitch, metrics, true,
                "http://127.0.0.1:" + port, "trading-platform", "prod", "default", "public");
        int applied = client.refresh();
        assertEquals(2, applied, "only degrade.* keys applied");
        assertTrue(degradeSwitch.isDegraded("product.list"));
        assertFalse(degradeSwitch.isDegraded("recommend"));
        assertFalse(degradeSwitch.snapshot().containsKey("order.timeout"), "non-degrade key ignored");
        assertTrue(client.lastSuccessAt() > 0);
        assertEquals("", client.lastError());

        // 配置中心切换为 false → 刷新后开关关闭
        body.set("{\"code\":\"0\",\"data\":{\"values\":{\"degrade.product.list\":\"false\"}}}");
        assertEquals(1, client.refresh());
        assertFalse(degradeSwitch.isDegraded("product.list"));
    }

    @Test
    void unreachableConfigCenterKeepsLastDegradeValues() {
        DegradeSwitch degradeSwitch = new DegradeSwitch();
        degradeSwitch.set("product.list", true);
        MetricsRegistry metrics = new MetricsRegistry();
        // 指向未监听端口
        ConfigCenterDegradeClient client = new ConfigCenterDegradeClient(degradeSwitch, metrics, true,
                "http://127.0.0.1:1", "trading-platform", "prod", "default", "public");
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
                "http://127.0.0.1:1", "trading-platform", "prod", "default", "public");
        assertEquals(0, client.refresh());
        assertFalse(client.isEnabled());
        assertFalse(degradeSwitch.isDegraded("product.list"));
    }
}