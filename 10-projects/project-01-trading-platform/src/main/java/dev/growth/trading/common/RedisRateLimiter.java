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

/**
 * T-P3 集中式限流（ADR-009 候选）：基于 Redis + Lua 脚本的固定窗口计数限流，
 * 多实例共享同一配额（单实例 RateLimiter 的局限：每实例各自计数，总配额 = 实例数 × 阈值）。
 * - Redis 不可达时降级为本地 RateLimiter（fail-open 到本地实现，避免限流组件故障拖垮下单）；
 * - 键：rl:{name}:{epochSecond}，过期 2 秒自动清理。
 * 不引入 Spring Data Redis，直接用 jedis 3.8.0（本地 m2 已有）。
 */
@Component
public class RedisRateLimiter {
    private static final Logger log = LoggerFactory.getLogger(RedisRateLimiter.class);
    private static final String SCRIPT =
            "local current = redis.call('INCR', KEYS[1]) " +
            "if current == 1 then redis.call('EXPIRE', KEYS[1], 2) end " +
            "if current > tonumber(ARGV[1]) then return 0 end " +
            "return 1";

    private final boolean enabled;
    private final String host;
    private final int port;
    private final RateLimiter localFallback;
    private volatile JedisPool pool;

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

    /** 返回 true 表示放行；Redis 不可达时退回本地令牌桶。 */
    public boolean tryAcquire(String name, int permitsPerSecond) {
        if (!enabled) {
            return localFallback.tryAcquire(name, permitsPerSecond);
        }
        String key = "rl:" + name + ":" + (System.currentTimeMillis() / 1000);
        try (Jedis jedis = pool().getResource()) {
            Object result = jedis.eval(SCRIPT, Collections.singletonList(key),
                    Collections.singletonList(String.valueOf(permitsPerSecond)));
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
        // 固定窗口键按秒隔离，测试可通过 flush 当前测试键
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