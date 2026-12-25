# 配置中心可观测性（E27/E28）

> 状态：**指标已接 Micrometer + Prometheus（E27）**；采集配置/告警规则/SLO 已建（E28，draft）。

## 文件

| 文件 | 作用 |
|---|---|
| `prometheus.yml` | Prometheus 采集配置（5s 抓 `/actuator/prometheus`，Basic 认证；`basic_auth.password_file` 为本地演示，生产改用 secret） |
| `alerts.yml` | 6 条告警规则（`promtool check rules` 校验通过） |
| `SLO.md` | SLI 定义（PromQL）+ SLO 目标 + 错误预算策略 |

## 暴露的指标（/actuator/prometheus）

- 业务：`longpoll_started_total`、`longpoll_woke_total`、`longpoll_timeout_total`、`longpoll_catch_up_total`、`publish_count_total`、`redis_publish_failed_total`
- 资源：`jvm_memory_used_bytes`、`jvm_gc_pause_seconds`、`process_cpu_usage`
- 连接池：`hikaricp_connections`、`hikaricp_connections_pending`
- Gauge：`config_longpoll_active`（当前挂起长轮询数）
- HTTP：`http_server_requests_seconds_*`

## 认证

`/actuator/prometheus` **需要 Basic 认证**（`ConfigSecurity` 显式 `.requestMatchers("/actuator/prometheus").authenticated()`）；
`/actuator/health` 匿名可访问；其它未匹配路径仍 `denyAll()`。

## 本地验证

```powershell
# 启动配置中心（18081）后：
Invoke-WebRequest -Uri 'http://127.0.0.1:18081/actuator/prometheus' -Headers @{Authorization="Basic <base64>"}
# 规则语法校验（Prometheus 2.53.2）
promtool check rules observability/alerts.yml
```

## 边界

- 未部署 Alertmanager / 通知渠道；SLO 为目标值，未做长期测量（见 [SLO.md](SLO.md)）。
- 单机本地采集，非生产容量结论。
