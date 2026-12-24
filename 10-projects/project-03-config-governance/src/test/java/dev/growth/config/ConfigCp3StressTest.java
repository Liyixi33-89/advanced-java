package dev.growth.config;

import dev.growth.config.application.ConfigService;
import dev.growth.config.application.LongPollingService;
import dev.growth.config.common.ConfigMetrics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * C-P3 长轮询并发压测（进程内，测挂起连接数与线程占用）：
 * - 200 个并发长轮询：CompletableFuture 挂起不应线性占用线程；
 * - 一次发布应唤醒全部 200 个连接；
 * - 唤醒延迟应在毫秒级；
 * - 活跃计数、唤醒计数与发布计数一致。
 *
 * 说明：这是进程内微基准，非生产容量结论；记录线程数变化与耗时。
 */
@SpringBootTest
@ActiveProfiles("test")
class ConfigCp3StressTest {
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
        metrics.reset();
    }

    @Test
    void twoHundredConcurrentLongPollsDoNotScaleThreads() throws Exception {
        configService.saveDraft("default", "prod", "stress-app", "public", "k", "v1", "STRING", "alice");
        configService.publish("default", "prod", "stress-app", "public", "alice");
        long appId = configService.appId("default", "prod", "stress-app", "public");
        jdbc.execute("DELETE FROM config_item");

        int n = 200;
        long threadsBefore = Thread.currentThread().getThreadGroup().activeCount();
        List<CompletableFuture<Map<String, Object>>> futures = new ArrayList<>(n);
        long begin = System.currentTimeMillis();
        for (int i = 0; i < n; i++) {
            futures.add(longPollingService.listenAsync(appId, Map.of(), 10_000));
        }
        long subscribeMs = System.currentTimeMillis() - begin;
        long threadsAfterSubscribe = Thread.currentThread().getThreadGroup().activeCount();
        assertEquals(n, metrics.activeLongPolls(), "all long polls pending");
        assertEquals(n, metrics.count("longpoll.started"));

        // 一次发布唤醒全部
        long publishAt = System.currentTimeMillis();
        configService.saveDraft("default", "prod", "stress-app", "public", "k", "v2", "STRING", "alice");
        configService.publish("default", "prod", "stress-app", "public", "alice");

        int woken = 0;
        for (CompletableFuture<Map<String, Object>> future : futures) {
            Map<String, Object> result = future.get(5, TimeUnit.SECONDS);
            if (!((List<?>) result.get("changedKeys")).isEmpty()) {
                woken++;
            }
        }
        long wakeLatencyMs = System.currentTimeMillis() - publishAt;
        assertEquals(n, woken, "all long polls must be woken by one publish");
        assertEquals(n, metrics.count("longpoll.woke"));
        assertEquals(0, metrics.activeLongPolls());
        long threadsAfterWake = Thread.currentThread().getThreadGroup().activeCount();

        int threadGrowth = (int) Math.max(threadsAfterSubscribe - threadsBefore,
                threadsAfterWake - threadsBefore);
        System.out.println("STRESS longPolls=" + n + " subscribeMs=" + subscribeMs
                + " wakeLatencyMs=" + wakeLatencyMs + " threadsBefore=" + threadsBefore
                + " threadsAfterSubscribe=" + threadsAfterSubscribe + " threadsAfterWake=" + threadsAfterWake);
        assertTrue(threadGrowth <= 10, "long polls must not scale threads, growth=" + threadGrowth);
        assertTrue(subscribeMs < 5_000, "subscribe must be fast, ms=" + subscribeMs);
    }

    @Test
    void publishUnderLoadKeepsMetricsConsistent() throws Exception {
        configService.saveDraft("default", "prod", "stress-count", "public", "k", "v1", "STRING", "alice");
        configService.publish("default", "prod", "stress-count", "public", "alice");
        long appId = configService.appId("default", "prod", "stress-count", "public");
        jdbc.execute("DELETE FROM config_item");
        long publishBefore = metrics.count("publish.count");

        List<CompletableFuture<Map<String, Object>>> futures = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            futures.add(longPollingService.listenAsync(appId, Map.of(), 5_000));
        }
        // 连续 3 次发布（每次都会唤醒尚未完成的请求；已完成的 future 不再计数）
        for (int round = 0; round < 3; round++) {
            configService.saveDraft("default", "prod", "stress-count", "public", "k", "v" + (round + 2), "STRING", "alice");
            configService.publish("default", "prod", "stress-count", "public", "alice");
            Thread.sleep(50);
        }
        for (CompletableFuture<Map<String, Object>> future : futures) {
            future.get(3, TimeUnit.SECONDS);
        }
        assertEquals(publishBefore + 3, metrics.count("publish.count"), "3 publishes counted");
        assertEquals(20, metrics.count("longpoll.woke"), "each listener woken exactly once");
        assertEquals(0, metrics.activeLongPolls(), "no listener left active");
    }
}