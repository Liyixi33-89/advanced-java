# E26 · Prometheus 落地（交易项目）

> 状态：**PASS**（真实交易应用 18082 + 真实 Prometheus 2.53.2 抓取；个人能力待评审）。

## 做了什么

1. **依赖**：交易项目 `pom.xml` 增加 `io.micrometer:micrometer-registry-prometheus`（版本由 Spring Boot 3.2.5 BOM 管理 = 1.12.5，与 `micrometer-core` 对齐）。
2. **端点**：`application.yml` 的 `management.endpoints.web.exposure.include` 加入 `prometheus`，并加通用标签 `management.metrics.tags.application=trading-platform`。
3. **采集配置**：`observability/prometheus.yml`（`scrape_interval: 5s`，抓 `/actuator/prometheus`）。
4. **Grafana 面板**：`observability/grafana-dashboard.json`（订单创建/限流/熔断 stat、下单延迟 P50/P95/P99、HTTP 状态码速率、JVM 堆、HikariCP 连接池、GC 停顿、JVM 线程数）。
5. **测试**：`PrometheusEndpointTest`（MockMvc 断言 `/actuator/prometheus` 含 JVM/HikariCP/业务指标，需 `@AutoConfigureObservability`）。
6. **端到端脚本**：`tools/verify-e26-prometheus.ps1`（启动应用 → 抓端点断言指标 → 可选真实 Prometheus 抓取 `up=1`）。

## 实测结果（2026-12-25）

```text
E26 endpoint bytes=21481
E26 metric jvm_memory_used_bytes = PRESENT
E26 metric hikaricp_connections = PRESENT
E26 metric http_server_requests_seconds = PRESENT
E26 metric trading_latency_seconds = PRESENT
E26 metric http_requests_total = PRESENT
E26 metric process_cpu_usage = PRESENT
E26 prometheus_scrape_up=1
E26 prometheus_hikaricp_series=1
RESULT PASS E26
```

## 关键坑（踩过）

| 现象 | 根因 | 解决 |
|---|---|---|
| 测试 `/actuator/prometheus` 返回 404 | Spring Boot 3 在测试中默认禁用 observability 导出（`ObservabilityContextCustomizerFactory` 注入 `management.defaults.metrics.export.enabled=false`） | 测试加 `@AutoConfigureObservability` |
| 真实应用暴露 4 个端点、测试只暴露 3 个 | 同上 | 同上 |
| Micrometer 指标名和源码名不一致 | Micrometer 把 `.` 转 `_`（`trading.latency` → `trading_latency_seconds`）；`MetricsRegistry` 打点用的是 `inc(name)` 的原始名 | 断言用转换后的名字/实际存在的指标 |
| 本地 m2 没有 1.12.5 的 prometheus registry | 只有 1.15.3/1.9.17 | 从 Maven Central 下载 1.12.5 jar/pom + `simpleclient_common 0.16.0` 到本地 m2 |

## 观测到的指标（示例）

- 业务：`trading_latency_seconds`（P50/P95/P99 分位）、`http_requests_total`、`post__api_orders_failed_total`（按 route+status 打标）。
- 资源：`jvm_memory_used_bytes`、`jvm_gc_pause_seconds`、`jvm_threads_live_threads`、`process_cpu_usage`。
- 连接池：`hikaricp_connections{pool=HikariPool-1}`、`hikaricp_connections_active/idle/pending`。
- HTTP：`http_server_requests_seconds_count{status=...}`。

## 边界

- 指标仅暴露，**未**做长期存储、告警规则、SLO 计算；Grafana 面板未在真实 Grafana 上导入验证（JSON 为模板）。
- Prometheus 抓取为单机本地、15s 内一次抓取；不是容量/压测结论。
- 配置/调度项目的指标仍是内存计数（`/api/configs/metrics`、`/api/metrics`），未接 Micrometer/Prometheus（后续可复用本方案）。
- `observability/prometheus.yml` 的 target 是 `127.0.0.1:8080`（默认端口）；脚本里临时覆盖为 `18082`。
