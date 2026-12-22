package dev.growth.trading;

import dev.growth.trading.common.OrderGuard;
import dev.growth.trading.common.RateLimiter;
import dev.growth.trading.domain.SkuRepository;
import dev.growth.trading.domain.StockRepository;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * T-P3 下单链路压测（真实 HTTP + 真实 MySQL）。
 * 默认跳过；显式运行：mvn -o -B -f .../pom.xml test -Dtest=OrderLoadBenchTest -Dbench=true
 * 结果只代表本机微基准，不是生产容量结论。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class OrderLoadBenchTest {
    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private SkuRepository skuRepository;
    @Autowired private StockRepository stockRepository;
    @Autowired private OrderGuard orderGuard;
    @Autowired private RateLimiter rateLimiter;

    @BeforeEach
    void seed() {
        Assumptions.assumeTrue(Boolean.getBoolean("bench"), "run with -Dbench=true");
        for (String table : List.of("recon_diff", "order_notification", "consumed_event", "idempotent_record",
                "outbox_event", "payment_callback_log", "payment", "stock_reserve", "order_item", "`order`",
                "stock", "sku", "product", "cart_item")) {
            jdbc.execute("DELETE FROM " + table);
        }
        jdbc.update("INSERT INTO product(id, name, status) VALUES (1, 'bench', 1)");
        skuRepository.insert(1L, 9901L, "sku-bench", "{}", new BigDecimal("10.00"));
        stockRepository.ensureStock(9901L, 100000);
        orderGuard.reset();
        rateLimiter.reset();
    }

    @Test
    void orderCreateBench() throws Exception {
        Assumptions.assumeTrue(Boolean.getBoolean("bench"), "run with -Dbench=true");
        int threads = Integer.getInteger("bench.threads", 16);
        int total = Integer.getInteger("bench.requests", 200);
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Long> latencies = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger ok = new AtomicInteger();
        AtomicInteger failed = new AtomicInteger();
        long start = System.nanoTime();
        List<Callable<Void>> tasks = new ArrayList<>();
        for (int i = 0; i < total; i++) {
            final int n = i;
            tasks.add(() -> {
                long t0 = System.nanoTime();
                String json = "{\"userId\":" + (n % 50 + 1) + ",\"skuId\":9901,\"quantity\":1,\"requestId\":\"bench-" + n + "\"}";
                HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/orders"))
                        .header("Content-Type", "application/json")
                        .timeout(Duration.ofSeconds(10))
                        .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                        .build();
                try {
                    HttpResponse<String> resp = client.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                    if (resp.statusCode() == 200) {
                        ok.incrementAndGet();
                    } else {
                        failed.incrementAndGet();
                    }
                } catch (Exception e) {
                    failed.incrementAndGet();
                } finally {
                    latencies.add((System.nanoTime() - t0) / 1_000_000);
                }
                return null;
            });
        }
        List<Future<Void>> futures = pool.invokeAll(tasks);
        for (Future<Void> f : futures) {
            f.get();
        }
        pool.shutdown();
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        List<Long> sorted = new ArrayList<>(latencies);
        Collections.sort(sorted);
        long p50 = sorted.get((int) (sorted.size() * 0.50));
        long p95 = sorted.get((int) (sorted.size() * 0.95));
        long p99 = sorted.get((int) (sorted.size() * 0.99));
        double qps = ok.get() / (elapsedMs / 1000.0);
        System.out.printf("BENCH orderCreate threads=%d requests=%d success=%d failed=%d errorRate=%.2f%% elapsedMs=%d qps=%.1f P50=%dms P95=%dms P99=%dms cpu=%d java=%s%n",
                threads, total, ok.get(), failed.get(), failed.get() * 100.0 / total, elapsedMs, qps,
                p50, p95, p99, Runtime.getRuntime().availableProcessors(), System.getProperty("java.version"));
    }
}