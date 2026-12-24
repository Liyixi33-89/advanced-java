package dev.growth.config.common;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * C-P1 跨实例变更广播抽象：单实例内使用内存事件总线；多实例可替换为 Redis Pub/Sub。
 * 长轮询挂起请求通过监听此总线被唤醒（double-check 后返回变更）。
 */
@Component
public class ConfigEventBus {
    private final ConcurrentHashMap<String, List<Listener>> listeners = new ConcurrentHashMap<>();
    private final RedisPubSub redisPubSub;
    private final ConfigMetrics metrics;

    public interface Listener {
        void onConfigChanged(long appId);
    }

    public ConfigEventBus(RedisPubSub redisPubSub, ConfigMetrics metrics) {
        this.redisPubSub = redisPubSub;
        this.metrics = metrics;
        this.redisPubSub.addListener((channel, message) -> {
            try {
                notifyLocal(Long.parseLong(message.trim()));
            } catch (NumberFormatException ignored) {
                // 非法消息忽略
            }
        });
    }

    public void subscribe(long appId, Listener listener) {
        listeners.computeIfAbsent(String.valueOf(appId), k -> new CopyOnWriteArrayList<>()).add(listener);
    }

    /** 本地通知 + （启用时）Redis Pub/Sub 跨实例广播；Redis 发布失败计入 redis.publish_failed。 */
    public void publish(long appId) {
        notifyLocal(appId);
        boolean published = redisPubSub.publish("config:changed", String.valueOf(appId));
        if (metrics != null) {
            metrics.inc("publish.count");
            if (!published && redisPubSub.isEnabled()) {
                metrics.inc("redis.publish_failed");
            }
        }
    }

    /** 仅本地通知（Redis 订阅线程收到广播后调用，避免回环再广播）。 */
    public void notifyLocal(long appId) {
        List<Listener> list = listeners.get(String.valueOf(appId));
        if (list == null) {
            return;
        }
        for (Listener listener : list) {
            try {
                listener.onConfigChanged(appId);
            } catch (RuntimeException ignored) {
                // 单个监听器异常不影响其他订阅者
            }
        }
    }

    /** 测试辅助：等待若干毫秒用于观察唤醒。 */
    public static boolean await(CountDownLatch latch, long timeoutMs) {
        try {
            return latch.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    public Map<String, Integer> subscriberCounts() {
        Map<String, Integer> out = new java.util.TreeMap<>();
        listeners.forEach((k, v) -> out.put(k, v.size()));
        return out;
    }
}