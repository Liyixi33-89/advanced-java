package dev.growth.config.application;

import dev.growth.config.common.ConfigEventBus;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * C-P1 长轮询：客户端带 md5 集合挂起，最长 waitMs；期间配置变更立即返回 changedKeys。
 * 使用 CompletableFuture 挂起（不占业务线程），变更通过 ConfigEventBus 唤醒，唤醒后 double-check。
 */
@Service
public class LongPollingService {
    private final ConfigService configService;
    private final ConfigEventBus eventBus;
    private final dev.growth.config.common.ConfigMetrics metrics;
    private final long defaultWaitMs;
    private final java.util.concurrent.ScheduledExecutorService timeoutScheduler =
            java.util.concurrent.Executors.newScheduledThreadPool(2, r -> {
                Thread t = new Thread(r, "config-longpoll-timer");
                t.setDaemon(true);
                return t;
            });

    public LongPollingService(ConfigService configService, ConfigEventBus eventBus,
                              dev.growth.config.common.ConfigMetrics metrics,
                              @org.springframework.beans.factory.annotation.Value(
                                      "${config.long-poll.default-wait-ms:30000}") long defaultWaitMs) {
        this.configService = configService;
        this.eventBus = eventBus;
        this.metrics = metrics;
        this.defaultWaitMs = defaultWaitMs;
    }

    /** 当前挂起的长轮询数量（观测用）。 */
    public long activeListeners() {
        return metrics.activeLongPolls();
    }

    /**
     * 非阻塞版本（供 Controller 的 DeferredResult 使用）：立即返回 CompletableFuture，
     * 不阻塞 Servlet 线程；变更/超时后由事件回调或调度器完成。
     */
    public java.util.concurrent.CompletableFuture<Map<String, Object>> listenAsync(
            long appId, Map<String, String> clientMd5, long waitMs) {
        return listenAsync(appId, clientMd5, waitMs, null);
    }

    /**
     * 带版本追赶的长轮询：客户端上报自己生效的 version。
     * - 若 clientVersion 落后于当前生效版本（例如跨实例通知丢失、客户端长期未收到事件），
     *   立即返回当前生效配置（changedKeys + values/md5/version + catchUp=true），不再挂起等待；
     * - 否则与不带 version 的行为一致（等事件或超时）。
     * 这是「丢通知后的最终收敛」：即使 Pub/Sub 丢消息，客户端下一次长轮询也会带旧 version 追上。
     */
    public java.util.concurrent.CompletableFuture<Map<String, Object>> listenAsync(
            long appId, Map<String, String> clientMd5, long waitMs, Long clientVersion) {
        long effectiveWait = waitMs > 0 ? Math.min(waitMs, defaultWaitMs) : defaultWaitMs;
        metrics.longPollStarted();
        // 版本追赶：客户端版本落后 → 立即返回最新配置（不依赖变更事件）
        if (clientVersion != null && clientVersion < configService.latestVersionOf(appId)) {
            metrics.longPollFinished();
            metrics.inc("longpoll.catch_up");
            return java.util.concurrent.CompletableFuture.completedFuture(catchUpResponse(appId, clientMd5));
        }
        List<String> initial = configService.changedKeys(appId, clientMd5);
        if (!initial.isEmpty()) {
            metrics.longPollFinished();
            return java.util.concurrent.CompletableFuture.completedFuture(response(appId, initial));
        }
        java.util.concurrent.CompletableFuture<Map<String, Object>> result = new java.util.concurrent.CompletableFuture<>();
        java.util.concurrent.atomic.AtomicBoolean done = new java.util.concurrent.atomic.AtomicBoolean(false);
        ConfigEventBus.Listener listener = changedAppId -> {
            if (changedAppId == appId && done.compareAndSet(false, true)) {
                metrics.longPollWoke();
                metrics.longPollFinished();
                result.complete(response(appId, configService.changedKeys(appId, clientMd5)));
            }
        };
        eventBus.subscribe(appId, listener);
        List<String> afterSubscribe = configService.changedKeys(appId, clientMd5);
        if (!afterSubscribe.isEmpty() && done.compareAndSet(false, true)) {
            metrics.longPollWoke();
            metrics.longPollFinished();
            return java.util.concurrent.CompletableFuture.completedFuture(response(appId, afterSubscribe));
        }
        java.util.concurrent.ScheduledExecutorService timer = timeoutScheduler;
        timer.schedule(() -> {
            if (done.compareAndSet(false, true)) {
                metrics.longPollTimeout();
                metrics.longPollFinished();
                result.complete(response(appId, configService.changedKeys(appId, clientMd5)));
            }
        }, effectiveWait, java.util.concurrent.TimeUnit.MILLISECONDS);
        return result;
    }

    public Map<String, Object> listen(long appId, Map<String, String> clientMd5, long waitMs) {
        long effectiveWait = waitMs > 0 ? Math.min(waitMs, defaultWaitMs) : defaultWaitMs;
        // first check：注册前已发生的变更不能丢
        List<String> initial = configService.changedKeys(appId, clientMd5);
        if (!initial.isEmpty()) {
            return response(appId, initial);
        }
        CompletableFuture<Void> future = new CompletableFuture<>();
        ConfigEventBus.Listener listener = changedAppId -> {
            if (changedAppId == appId) {
                future.complete(null);
            }
        };
        eventBus.subscribe(appId, listener);
        try {
            // double-check：注册监听器后再查一次，避免注册窗口内的变更丢失
            List<String> afterSubscribe = configService.changedKeys(appId, clientMd5);
            if (!afterSubscribe.isEmpty()) {
                return response(appId, afterSubscribe);
            }
            future.get(effectiveWait, TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.TimeoutException ignored) {
            // 超时返回空 changedKeys
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (java.util.concurrent.ExecutionException ignored) {
            // 监听器异常，按超时处理
        } finally {
            future.complete(null);
        }
        List<String> changed = configService.changedKeys(appId, clientMd5);
        return response(appId, changed);
    }

    private Map<String, Object> response(long appId, List<String> changedKeys) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("appId", appId);
        out.put("changedKeys", changedKeys);
        if (!changedKeys.isEmpty()) {
            Map<String, Object> pull = configService.pullByAppId(appId);
            out.put("md5", pull.get("md5"));
            out.put("values", pull.get("values"));
            out.put("version", pull.get("version"));
        }
        return out;
    }

    /** 版本追赶响应：始终带最新 values/md5/version，并标记 catchUp=true。 */
    private Map<String, Object> catchUpResponse(long appId, Map<String, String> clientMd5) {
        Map<String, Object> pull = configService.pullByAppId(appId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("appId", appId);
        out.put("changedKeys", configService.changedKeys(appId, clientMd5));
        out.put("md5", pull.get("md5"));
        out.put("values", pull.get("values"));
        out.put("version", pull.get("version"));
        out.put("catchUp", true);
        return out;
    }
}