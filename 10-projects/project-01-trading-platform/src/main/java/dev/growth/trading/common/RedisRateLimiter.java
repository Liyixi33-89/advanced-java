package dev.growth.trading.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPoolConfig;

import jakarta.annotation.PreDestroy;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * T-P3 集中式限流（ADR-009）：Redis + Lua，多实例共享配额；Redis 不可达时降级为本地 RateLimiter。
 * 两种算法：
 * - fixed（默认）：固定窗口 INCR/EXPIRE，简单但存在窗口边界突刺（窗口前后各 1ms 可双倍放行）；
 * - sliding：ZSet 滑动窗口（ZREMRANGEBYSCORE + ZCARD + ZADD），按请求时间戳滑动计算，消除边界突刺。
 * 键：rl:{name}:{epochSecond}（fixed）/ rl:sw:{name}（sliding）；不引入 Spring Data Redis，使用 jedis 3.8.0。
 */
@Component
public class RedisRateLimiter {
    private static final Logger log = LoggerFactory.getLogger(RedisRateLimiter.class);

    private static final String FIXED_SCRIPT =
            "local current = redis.call('INCR', KEYS[1]) " +
            "if current == 1 then redis.call('EXPIRE', KEYS[1], 2) end " +
            "if current > tonumber(ARGV[1]) then return 0 end " +
            "return 1";

    private static final String SLIDING_SCRIPT =
            "local key = KEYS[1] " +
            "local now = tonumber(ARGV[1]) " +
            "local windowMs = tonumber(ARGV[2]) " +
            "local permits = tonumber(ARGV[3]) " +
            "local member = ARGV[4] " +
            "redis.call('ZREMRANGEBYSCORE', key, 0, now - windowMs) " +
            "if redis.call('ZCARD', key) >= permits then return 0 end " +
            "redis.call('ZADD', key, now, member) " +
            "redis.call('PEXPIRE', key, windowMs) " +
            "return 1";

    private final boolean enabled;
    private final String host;
    private final int port;
    private final RateLimiter localFallback;
    private volatile JedisPool pool;
    private final AtomicLong sequence = new AtomicLong();

    @Value("${trading.rate-limit.redis-mode:fixed}")
    private String mode = "fixed";

    public RedisRateLimiter(@Value("${trading.rate-limit.redis-enabled:false}") boolean enabled,
                            @Value("${trading.rate-limit.redis-host:127.0.0.1}") String host,
                            @Value("${trading.rate-limit.redis-port:6379}") int port,
                            RateLimiter localFallback) {
        this.enabled = enabled;
        this.host = host;
        this.port = port;
        this.localFallback = localFallback;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public String mode() {
        return mode;
    }

    public void setMode(String mode) {
        this.mode = mode == null ? "fixed" : mode;
    }

    /** 返回 true 表示放行；Redis 不可达时退回本地令牌桶。 */
    public boolean tryAcquire(String name, int permitsPerSecond) {
        if (!enabled) {
            return localFallback.tryAcquire(name, permitsPerSecond);
        }
        try (Jedis jedis = pool().getResource()) {
            Object result;
            if ("sliding".equalsIgnoreCase(mode)) {
                long nowMs = System.currentTimeMillis();
                String key = "rl:sw:" + name;
                String member = nowMs + "-" + sequence.incrementAndGet();
                result = jedis.eval(SLIDING_SCRIPT, Collections.singletonList(key),
                        List.of(String.valueOf(nowMs), "1000", String.valueOf(permitsPerSecond), member));
            } else {
                String key = "rl:" + name + ":" + (System.currentTimeMillis() / 1000);
                result = jedis.eval(FIXED_SCRIPT, Collections.singletonList(key),
                        Collections.singletonList(String.valueOf(permitsPerSecond)));
            }
            return Long.valueOf(1L).equals(result) || "1".equals(String.valueOf(result));
        } catch (RuntimeException e) {
            log.warn("redis rate limiter unavailable, fallback to local: {}", e.getMessage());
            return localFallback.tryAcquire(name, permitsPerSecond);
        }
    }

    private JedisPool pool() {
        JedisPool current = pool;
        if (current == null) {
            synchronized (this) {
                if (pool == null) {
                    JedisPoolConfig config = new JedisPoolConfig();
                    config.setMaxTotal(16);
                    config.setMaxIdle(8);
                    config.setMinIdle(0);
                    pool = new JedisPool(config, host, port, 500);
                }
                current = pool;
            }
        }
        return current;
    }

    public void reset() {
        if (!enabled) {
            localFallback.reset();
        }
    }

    @PreDestroy
    public void close() {
        if (pool != null) {
            pool.close();
        }
    }
}