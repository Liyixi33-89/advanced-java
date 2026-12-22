package dev.growth.trading.common;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/**
 * T-P3 最小可观测性：内存计数器（请求总数/失败数/限流数/熔断数/延迟分桶），
 * 并桥接 Micrometer（spring-boot-actuator 自动配置的 MeterRegistry），
 * 使 /actuator/metrics 可查询（如 trading.requests.total、trading.latency）。
 * 不引入 Prometheus 依赖；/actuator/metrics 为 Spring Boot 内置端点。
 */
@Component
public class MetricsRegistry {
    private final ConcurrentHashMap<String, LongAdder> counters = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, AtomicLong> gauges = new ConcurrentHashMap<>();
    private final MeterRegistry meterRegistry;

    public MetricsRegistry() {
        this.meterRegistry = null;
    }

    @Autowired
    public MetricsRegistry(MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
    }
    /** 延迟直方图：按固定分桶统计（毫秒）。 */
    private static final long[] BUCKETS_MS = {5, 10, 25, 50, 100, 250, 500, 1000, 5000};
    private final ConcurrentHashMap<String, LongAdder[]> histograms = new ConcurrentHashMap<>();

    public void inc(String name) {
        counters.computeIfAbsent(name, k -> new LongAdder()).increment();
        if (meterRegistry != null) {
            Counter.builder(sanitize(name)).register(meterRegistry).increment();
        }
    }

    public void add(String name, long delta) {
        counters.computeIfAbsent(name, k -> new LongAdder()).add(delta);
        if (meterRegistry != null) {
            Counter.builder(sanitize(name)).register(meterRegistry).increment((double) delta);
        }
    }

    /** Micrometer 指标名规范：点分小写（如 http.requests.total）。 */
    private static String sanitize(String name) {
        String cleaned = name.toLowerCase().replace(' ', '.').replace('/', '.');
        return cleaned.chars().allMatch(c -> Character.isLetterOrDigit(c) || c == '.' || c == '_') ? cleaned : "trading.metric";
    }

    public long count(String name) {
        LongAdder adder = counters.get(name);
        return adder == null ? 0 : adder.sum();
    }

    public void gauge(String name, long value) {
        gauges.computeIfAbsent(name, k -> new AtomicLong()).set(value);
    }

    public void observeLatency(String name, long elapsedMs) {
        LongAdder[] buckets = histograms.computeIfAbsent(name, k -> {
            LongAdder[] out = new LongAdder[BUCKETS_MS.length + 1];
            for (int i = 0; i < out.length; i++) {
                out[i] = new LongAdder();
            }
            return out;
        });
        int idx = BUCKETS_MS.length;
        for (int i = 0; i < BUCKETS_MS.length; i++) {
            if (elapsedMs <= BUCKETS_MS[i]) {
                idx = i;
                break;
            }
        }
        buckets[idx].increment();
        if (meterRegistry != null) {
            Timer.builder("trading.latency").tag("route", sanitize(name))
                    .publishPercentiles(0.5, 0.95, 0.99)
                    .register(meterRegistry)
                    .record(elapsedMs, java.util.concurrent.TimeUnit.MILLISECONDS);
        }
    }

    public Map<String, Object> snapshot() {
        Map<String, Object> result = new java.util.LinkedHashMap<>();
        Map<String, Long> counterView = new java.util.TreeMap<>();
        counters.forEach((k, v) -> counterView.put(k, v.sum()));
        result.put("counters", counterView);
        Map<String, Long> gaugeView = new java.util.TreeMap<>();
        gauges.forEach((k, v) -> gaugeView.put(k, v.get()));
        result.put("gauges", gaugeView);
        Map<String, Map<String, Long>> histView = new java.util.TreeMap<>();
        histograms.forEach((k, v) -> {
            Map<String, Long> buckets = new java.util.LinkedHashMap<>();
            for (int i = 0; i <= BUCKETS_MS.length; i++) {
                String label = i < BUCKETS_MS.length ? "<=" + BUCKETS_MS[i] + "ms" : ">5000ms";
                buckets.put(label, v[i].sum());
            }
            histView.put(k, buckets);
        });
        result.put("latencyHistograms", histView);
        return result;
    }

    public void reset() {
        counters.clear();
        gauges.clear();
        histograms.clear();
    }
}