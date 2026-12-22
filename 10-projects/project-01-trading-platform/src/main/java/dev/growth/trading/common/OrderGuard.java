package dev.growth.trading.common;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * T-P3 下单链路保护：限流 + 熔断。
 * 限流按「下单接口」维度；熔断保护「下单写链路」（DB 写入成功/失败反馈）。
 * 单实例内存实现；多实例需集中式限流/集群熔断（本项目未实现）。
 */
@Component
public class OrderGuard {
    private final RateLimiter rateLimiter;
    private final RedisRateLimiter redisRateLimiter;
    private final CircuitBreaker breaker;
    private final MetricsRegistry metrics;
    private final int permitsPerSecond;

    @org.springframework.beans.factory.annotation.Autowired
    public OrderGuard(RateLimiter rateLimiter, RedisRateLimiter redisRateLimiter, MetricsRegistry metrics,
                      @Value("${trading.rate-limit.order-permits-per-second:200}") int permitsPerSecond) {
        this.rateLimiter = rateLimiter;
        this.redisRateLimiter = redisRateLimiter;
        this.metrics = metrics;
        this.permitsPerSecond = permitsPerSecond;
        this.breaker = new CircuitBreaker(20, 10, 0.5, 5_000, 5, 3);
    }

    /** 测试/无 Spring 场景构造（仅本地限流）。 */
    public OrderGuard(RateLimiter rateLimiter, MetricsRegistry metrics, int permitsPerSecond) {
        this(rateLimiter, new RedisRateLimiter(false, "127.0.0.1", 6379, rateLimiter), metrics, permitsPerSecond);
    }

    /** 调用前检查：返回 null 表示放行，否则返回拒绝原因。 */
    public String check() {
        boolean allowed = redisRateLimiter.isEnabled()
                ? redisRateLimiter.tryAcquire("order.create", permitsPerSecond)
                : rateLimiter.tryAcquire("order.create", permitsPerSecond);
        if (!allowed) {
            metrics.inc("order.rate_limited");
            return "RATE_LIMITED";
        }
        if (!breaker.tryAcquire()) {
            metrics.inc("order.circuit_open");
            return "CIRCUIT_OPEN";
        }
        return null;
    }

    public void onSuccess() {
        breaker.recordSuccess();
    }

    public void onFailure() {
        breaker.recordFailure();
    }

    public CircuitBreaker breaker() {
        return breaker;
    }

    public CircuitBreaker.State state() {
        return breaker.state();
    }

    public void reset() {
        breaker.reset();
        rateLimiter.reset();
        redisRateLimiter.reset();
    }

    public boolean redisRateLimiterEnabled() {
        return redisRateLimiter.isEnabled();
    }
}