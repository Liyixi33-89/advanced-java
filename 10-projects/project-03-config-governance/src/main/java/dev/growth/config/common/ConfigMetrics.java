package dev.growth.config.common;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * C-P3 配置中心可观测性指标：
 * - 内存计数（`GET /api/configs/metrics` 快照，保留原有观测接口）；
 * - 桥接 Micrometer（`/actuator/prometheus` 暴露，E27）：
 *   - longpoll.started / longpoll.woke / longpoll.timeout / longpoll.catch_up → Counter
 *   - publish.count / redis.publish_failed → Counter
 *   - config.longpoll.active（Gauge，当前挂起的长轮询数）
 *   - longpoll.active：当前挂起的长轮询数（观察线程/连接占用）
 *   - listen.rejected：长轮询参数非法被拒
 *   - client.report：客户端上报次数
 */
@Component
public class ConfigMetrics {
    private final ConcurrentHashMap<String, AtomicLong> counters = new ConcurrentHashMap<>();
    private final AtomicLong activeLongPolls = new AtomicLong();
    private final MeterRegistry meterRegistry;

    /** 无 Spring / 无 Micrometer 场景（测试直接 new）。 */
    public ConfigMetrics() {
        this(null);
    }

    @Autowired
    public ConfigMetrics(MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
        if (meterRegistry != null) {
            Gauge.builder("config.longpoll.active", activeLongPolls, AtomicLong::get)
                    .description("current pending long-poll listeners")
                    .register(meterRegistry);
        }
    }

    public void inc(String name) {
        counters.computeIfAbsent(name, k -> new AtomicLong()).incrementAndGet();
        if (meterRegistry != null) {
            Counter.builder(sanitize(name)).register(meterRegistry).increment();
        }
    }

    public void add(String name, long delta) {
        counters.computeIfAbsent(name, k -> new AtomicLong()).addAndGet(delta);
        if (meterRegistry != null) {
            Counter.builder(sanitize(name)).register(meterRegistry).increment(delta);
        }
    }

    public long count(String name) {
        AtomicLong value = counters.get(name);
        return value == null ? 0 : value.get();
    }

    public void longPollStarted() {
        activeLongPolls.incrementAndGet();
        inc("longpoll.started");
    }

    public void longPollFinished() {
        activeLongPolls.decrementAndGet();
    }

    public void longPollWoke() {
        inc("longpoll.woke");
    }

    public void longPollTimeout() {
        inc("longpoll.timeout");
    }

    public long activeLongPolls() {
        return activeLongPolls.get();
    }

    /** 指标快照（供 /metrics 接口与测试断言）。 */
    public Map<String, Object> snapshot() {
        Map<String, Object> out = new LinkedHashMap<>();
        Map<String, Long> sorted = new java.util.TreeMap<>();
        counters.forEach((k, v) -> sorted.put(k, v.get()));
        out.put("counters", sorted);
        out.put("activeLongPolls", activeLongPolls.get());
        return out;
    }

    public void reset() {
        counters.clear();
        activeLongPolls.set(0);
    }

    /** Micrometer 名称只允许字母数字与 . _ -，其余字符替换为下划线。 */
    static String sanitize(String name) {
        return name.replaceAll("[^a-zA-Z0-9._-]", "_");
    }
}