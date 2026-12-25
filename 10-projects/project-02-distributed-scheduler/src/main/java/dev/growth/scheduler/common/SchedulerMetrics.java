package dev.growth.scheduler.common;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * S-P3 调度可观测性指标：
 * - 内存计数（`GET /api/metrics` 快照），
 * - 桥接 Micrometer（`/actuator/prometheus` 暴露，E27）：
 *   cron.tick / cron.triggered / cron.skipped / cron.not_leader、
 *   worker.executed / worker.success / worker.failed / worker.canceled / worker.pull_empty、
 *   leader.keepalive_ok / leader.keepalive_failed / leader.recampaign → Counter。
 */
@Component
public class SchedulerMetrics {
    private final ConcurrentHashMap<String, AtomicLong> counters = new ConcurrentHashMap<>();
    private final MeterRegistry meterRegistry;

    /** 无 Spring / 无 Micrometer 场景（测试直接 new）。 */
    public SchedulerMetrics() {
        this(null);
    }

    @Autowired
    public SchedulerMetrics(MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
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

    public Map<String, Object> snapshot() {
        Map<String, Long> sorted = new TreeMap<>();
        counters.forEach((k, v) -> sorted.put(k, v.get()));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("counters", sorted);
        return out;
    }

    public void reset() {
        counters.clear();
    }

    /** Micrometer 名称只允许字母数字与 . _ -，其余字符替换为下划线。 */
    static String sanitize(String name) {
        return name.replaceAll("[^a-zA-Z0-9._-]", "_");
    }
}