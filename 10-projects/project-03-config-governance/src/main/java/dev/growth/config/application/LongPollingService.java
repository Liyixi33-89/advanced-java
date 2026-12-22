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
    private final long defaultWaitMs;

    public LongPollingService(ConfigService configService, ConfigEventBus eventBus,
                              @org.springframework.beans.factory.annotation.Value(
                                      "${config.long-poll.default-wait-ms:30000}") long defaultWaitMs) {
        this.configService = configService;
        this.eventBus = eventBus;
        this.defaultWaitMs = defaultWaitMs;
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
}