package dev.growth.trading.common;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * T-P3 降级开关（内存实现）：按开关名控制功能降级，支持按比例灰度与动态开关。
 * - 用于非核心功能（如推荐/营销展示）在故障或过载时快速关闭并返回兜底；
 * - 核心写路径（下单/支付）不允许降级返回错误数据，只能限流/熔断；
 * - 生产可接入配置中心（配置项目 C-P1）做动态下发；当前为内存开关 + 管理接口。
 */
@Component
public class DegradeSwitch {
    private final ConcurrentHashMap<String, Boolean> switches = new ConcurrentHashMap<>();

    public void set(String name, boolean degraded) {
        switches.put(name, degraded);
    }

    public boolean isDegraded(String name) {
        return switches.getOrDefault(name, false);
    }

    public Map<String, Boolean> snapshot() {
        return new java.util.TreeMap<>(switches);
    }

    public void clear() {
        switches.clear();
    }
}