package dev.growth.trading.common;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;

/**
 * T-P3 最小限流：按接口名的令牌桶（懒填充）。容量/速率可配置，默认对下单接口启用。
 * 单实例内存实现；多实例精确限流需集中式或集群流控（本项目未实现）。
 */
@Component
public class RateLimiter {
    private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<>();
    private final boolean enabled;
    private final int defaultPermitsPerSecond;

    public RateLimiter(@Value("${trading.rate-limit.enabled:true}") boolean enabled,
                       @Value("${trading.rate-limit.default-permits-per-second:100}") int defaultPermitsPerSecond) {
        this.enabled = enabled;
        this.defaultPermitsPerSecond = defaultPermitsPerSecond;
    }

    public boolean tryAcquire(String name) {
        return tryAcquire(name, defaultPermitsPerSecond);
    }

    public boolean tryAcquire(String name, int permitsPerSecond) {
        if (!enabled) {
            return true;
        }
        Bucket bucket = buckets.computeIfAbsent(name, k -> new Bucket(permitsPerSecond));
        return bucket.tryAcquire(permitsPerSecond);
    }

    public void reset() {
        buckets.clear();
    }

    public boolean isEnabled() {
        return enabled;
    }

    private static final class Bucket {
        private final double capacity;
        private double tokens;
        private long lastRefillNanos;

        Bucket(int permitsPerSecond) {
            this.capacity = permitsPerSecond;
            this.tokens = permitsPerSecond;
            this.lastRefillNanos = System.nanoTime();
        }

        synchronized boolean tryAcquire(int permitsPerSecond) {
            long now = System.nanoTime();
            double elapsedSeconds = (now - lastRefillNanos) / 1_000_000_000.0;
            if (elapsedSeconds > 0) {
                tokens = Math.min(capacity, tokens + elapsedSeconds * permitsPerSecond);
                lastRefillNanos = now;
            }
            if (tokens >= 1.0) {
                tokens -= 1.0;
                return true;
            }
            return false;
        }
    }
}