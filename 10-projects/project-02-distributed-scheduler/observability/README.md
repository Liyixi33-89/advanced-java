# 调度平台可观测性（E27/E28）

> 状态：**指标已接 Micrometer + Prometheus（E27）**；采集配置/告警规则/SLO 已建（E28，draft）。

## 文件

| 文件 | 作用 |
|---|---|
| `prometheus.yml` | Prometheus 采集配置（5s 抓 `/actuator/prometheus`，8082 端口） |
| `alerts.yml` | 7 条告警规则（`promtool check rules` 校验通过） |
| `SLO.md` | SLI 定义（PromQL）+ SLO 目标 + 错误预算策略 |

## 暴露的指标（/actuator/prometheus）

- 业务：`cron_tick_total`、`cron_triggered_total`、`cron_skipped_total`、`cron_not_leader_total`、`worker_executed_total`、`worker_success_total`、`worker_failed_total`、`worker_canceled_total`、`worker_pull_empty_total`、`worker_report_rejected_total`、`leader_keepalive_ok_total`、`leader_keepalive_failed_total`、`leader_recampaign_total`
- 资源：`jvm_memory_used_bytes`、`jvm_gc_pause_seconds`、`process_cpu_usage`
- 连接池：`hikaricp_connections`、`hikaricp_connections_pending`
- HTTP：`http_server_requests_seconds_*`

> 注：执行超时当前计入 `worker_failed_total`（`WorkerExecutor` 对 FAILED 与 TIMEOUT 统一计 `worker.failed`），无独立 `worker.timeout` 指标。

## 本地验证

```powershell
# 启动调度（8082）后：
Invoke-WebRequest -Uri 'http://127.0.0.1:8082/actuator/prometheus'
# 规则语法校验（Prometheus 2.53.2）
promtool check rules observability/alerts.yml
```

## 边界

- 未部署 Alertmanager / 通知渠道；SLO 为目标值，未做长期测量（见 [SLO.md](SLO.md)）。
- etcd 分区演练（E24）是机制验证，不等价于 SLO 达成率。
