package lab.load;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * E12：本机 HTTP 微基准，记录成功吞吐、P50/P95/P99、错误率与运行硬件。
 * 这不是生产容量压测：负载模型固定、单机回环、服务处理时间固定 2ms。
 */
public final class LoadTestLab {
    private static final int REQUESTS = 3000;
    private static final int CLIENTS = 64;

    private LoadTestLab() { }

    public static void main(String[] args) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/work", exchange -> {
            try {
                Thread.sleep(2);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] body = "ok".getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        ExecutorService serverPool = Executors.newFixedThreadPool(CLIENTS);
        server.setExecutor(serverPool);
        server.start();
        int port = server.getAddress().getPort();
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        CountDownLatch done = new CountDownLatch(REQUESTS);
        ExecutorService clientPool = Executors.newFixedThreadPool(CLIENTS);
        AtomicInteger success = new AtomicInteger();
        AtomicInteger errors = new AtomicInteger();
        List<Long> latencies = Collections.synchronizedList(new ArrayList<>());
        long start = System.nanoTime();
        for (int i = 0; i < REQUESTS; i++) {
            clientPool.submit(() -> {
                long t0 = System.nanoTime();
                try {
                    HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/work"))
                            .timeout(Duration.ofSeconds(3)).GET().build();
                    int status = client.send(req, HttpResponse.BodyHandlers.discarding()).statusCode();
                    if (status == 200) success.incrementAndGet(); else errors.incrementAndGet();
                } catch (Exception e) {
                    errors.incrementAndGet();
                } finally {
                    latencies.add((System.nanoTime() - t0) / 1_000_000);
                    done.countDown();
                }
            });
        }
        boolean completed = done.await(30, TimeUnit.SECONDS);
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        clientPool.shutdownNow();
        server.stop(0);
        serverPool.shutdownNow();
        List<Long> sorted = new ArrayList<>(latencies);
        Collections.sort(sorted);
        long p50 = percentile(sorted, 50);
        long p95 = percentile(sorted, 95);
        long p99 = percentile(sorted, 99);
        double qps = elapsedMs == 0 ? 0 : REQUESTS * 1000.0 / elapsedMs;
        double errorRate = errors.get() * 100.0 / REQUESTS;
        System.out.printf("E12 requests=%d success=%d errors=%d errorRate=%.2f%% elapsedMs=%d qps=%.1f P50=%dms P95=%dms P99=%dms%n",
                REQUESTS, success.get(), errors.get(), errorRate, elapsedMs, qps, p50, p95, p99);
        System.out.printf("E12 environment=java:%s os:%s/%s cpus=%d maxMemoryMB=%d%n",
                System.getProperty("java.version"), System.getProperty("os.name"),
                System.getProperty("os.arch"), Runtime.getRuntime().availableProcessors(),
                Runtime.getRuntime().maxMemory() / (1024 * 1024));
        boolean ok = check("loadCompletes", completed && success.get() == REQUESTS && errors.get() == 0,
                "success=" + success.get() + " expected=" + REQUESTS);
        boolean metricsOk = check("latencyPercentilesOrdered", p50 <= p95 && p95 <= p99 && qps > 0,
                "P50=" + p50 + " P95=" + p95 + " P99=" + p99 + " qps=" + qps);
        System.out.println("RESULT " + (ok && metricsOk ? "PASS" : "FAIL") + " E12");
        System.exit(ok && metricsOk ? 0 : 1);
    }

    private static long percentile(List<Long> sorted, int percentile) {
        if (sorted.isEmpty()) return 0;
        int index = (int) Math.ceil(percentile / 100.0 * sorted.size()) - 1;
        return sorted.get(Math.max(0, Math.min(index, sorted.size() - 1)));
    }

    private static boolean check(String name, boolean condition, String detail) {
        System.out.println("ASSERT " + name + " " + (condition ? "OK" : "FAIL") + " " + detail);
        return condition;
    }
}