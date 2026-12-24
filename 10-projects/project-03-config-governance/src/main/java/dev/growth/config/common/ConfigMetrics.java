package dev.growth.config.common;

import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * C-P3 配置中心可观测性指标（内存计数，暴露 GET /api/configs/metrics）：
 * - longpoll.active：当前挂起的长轮询数（观察线程/连接占用）
 * - longpoll.started / longpoll.woke / longpoll.timeout：长轮询开始/被变更唤醒/超时返回
 * - publish.count：发布次数；publish.failed：发布失败次数
 * - listen.rejected：长轮询参数非法被拒
 * - redis.publish_failed：Redis 不可达降级次数
 * - client.report：客户端上报次数
 */
@Component
public class ConfigMetrics {
    private final ConcurrentHashMap<String, AtomicLong> counters = new ConcurrentHashMap<>();
    private final AtomicLong activeLongPolls = new AtomicLong();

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
}