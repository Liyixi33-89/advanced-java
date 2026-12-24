package dev.growth.scheduler.common;

import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * S-P3 调度可观测性指标（内存计数，暴露 GET /api/metrics）：
 * - cron.tick / cron.triggered / cron.skipped / cron.not_leader：Cron 调度扫描
 * - worker.executed / worker.success / worker.failed / worker.timeout / worker.canceled
 * - leader.keepalive_ok / leader.keepalive_failed / leader.recampaign
 * - worker.pull_empty：拉取不到任务
 */
@Component
public class SchedulerMetrics {
    private final ConcurrentHashMap<String, AtomicLong> counters = new ConcurrentHashMap<>();

    public void inc(String name) {
        counters.computeIfAbsent(name, k -> new AtomicLong()).incrementAndGet();
    }

    public void add(String name, long delta) {
        counters.computeIfAbsent(name, k -> new AtomicLong()).addAndGet(delta);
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
}