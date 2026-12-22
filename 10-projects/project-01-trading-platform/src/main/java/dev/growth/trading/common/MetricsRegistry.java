package dev.growth.trading.common;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/**
 * T-P3 最小可观测性：内存计数器（请求总数/失败数/限流数/熔断数/延迟分桶）。
 * 不引入 Micrometer，只做可验证的最小实现；不宣称生产级监控。
 */
@Component
public class MetricsRegistry {
    private final ConcurrentHashMap<String, LongAdder> counters = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, AtomicLong> gauges = new ConcurrentHashMap<>();
    /** 延迟直方图：按固定分桶统计（毫秒）。 */
    private static final long[] BUCKETS_MS = {5, 10, 25, 50, 100, 250, 500, 1000, 5000};
    private final ConcurrentHashMap<String, LongAdder[]> histograms = new ConcurrentHashMap<>();

    public void inc(String name) {
        counters.computeIfAbsent(name, k -> new LongAdder()).increment();
    }

    public void add(String name, long delta) {
        counters.computeIfAbsent(name, k -> new LongAdder()).add(delta);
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