# 调度平台 SLO / SLI 定义

> 状态：**定义（draft）**；指标已通过 `/actuator/prometheus` 暴露（E27），
> 但本仓库**未**部署 Alertmanager 与长期存储，SLO 数值为**目标**，不是实测达成率。

## 服务边界

- 服务：`distributed-scheduler`（分布式调度，端口 8082）
- 关键依赖：etcd（选主/租约，Leader 调度）、MySQL（任务/执行/重试/分片/fence）
- 角色：Leader（触发 Cron）与 Worker（拉取执行）

## SLI（指标定义，全部来自 /actuator/prometheus）

| SLI | PromQL 表达式 | 说明 |
|---|---|---|
| 可用性 | `up{job="distributed-scheduler"}` | 抓取成功=1 |
| Leader 续约成功率 | `sum(rate(leader_keepalive_ok_total[5m])) / clamp_min(sum(rate(leader_keepalive_ok_total[5m])) + sum(rate(leader_keepalive_failed_total[5m])),1)` | 续约成功/总续约 |
| Cron 触发速率 | `sum(rate(cron_triggered_total[5m]))` | 触发数/秒 |
| 调度器失去领导 | `sum(rate(leader_keepalive_failed_total[5m]))` | >0 即告警（Cron 停） |
| Worker 失败率 | `sum(rate(worker_failed_total[5m])) / clamp_min(sum(rate(worker_executed_total[5m])),1)` | 失败/执行 |
| Worker 成功速率 | `sum(rate(worker_success_total[5m]))` | 成功执行数/秒 |
| 回报被拒 | `sum(rate(worker_report_rejected_total[5m]))` | 重派后旧 Worker 迟到回报 |
| 空拉取 | `sum(rate(worker_pull_empty_total[5m]))` | 无任务可执行 |
| 执行速率 | `sum(rate(worker_executed_total[5m]))` | 拉取并执行数量/秒 |
| DB 连接池等待 | `hikaricp_connections_pending{application="distributed-scheduler"}` | 数据库压力 |

## SLO（目标值，示例口径，未做长期测量）

| SLO | 目标 | 测量窗口 | 错误预算 |
|---|---|---|---|
| 可用性 | ≥ 99.9% | 30 天 | 43.2 分钟/月 |
| Leader 续约成功率 | ≥ 99.9% | 30 天 | — |
| 任务执行成功率 | ≥ 99% | 30 天 | — |
| Cron 触发不中断（除选举窗口） | ≥ 99.5% | 30 天 | — |

> **口径说明**：本仓库**没有**真实生产流量与长期窗口，SLO 是**指标定义 + 阈值约定**，
> 用于接入 Prometheus 长期存储 / Alertmanager 后测量；E24 的 etcd 分区演练是机制验证，不等价于 SLO 达成率。

## 告警（与 alerts.yml 对应）

| 告警 | 触发 | 严重度 |
|---|---|---|
| `SchedulerDown` | `up == 0` 30s | critical |
| `SchedulerLeaderLost` | `leader.keepalive_failed` 增长 1m | critical |
| `SchedulerCampaignFailure` | `cron.not_leader` 增长且 `cron.triggered` 为 0 5m | warning |
| `SchedulerWorkerFailureRatioHigh` | 失败率 > 20% 5m | warning |
| `SchedulerReportRejected` | `worker.report_rejected` 增长 2m | warning |
| `SchedulerPullEmptyHigh` | `worker.pull_empty` > 10/s 5m | info |
| `SchedulerDbPoolPending` | `hikaricp_connections_pending > 0` 1m | warning |

> 注：执行超时当前计入 `worker_failed_total`（没有独立 `worker.timeout` 指标）。

## 错误预算策略（示例）

- 预算充足：正常；
- 预算消耗 > 50%：暂停非必要变更，先查 Leader 续约/etcd；
- 预算耗尽：仅修复类变更；若 Leader 长期失联，先恢复 etcd quorum。

## 边界与未做

- 未部署 Alertmanager 与通知渠道；告警规则仅通过 `promtool check rules` 校验（配置 6 条、调度 7 条）。
- 未做长期存储与 SLO 实际达成率测量。
- 调度压测（`SchedulerThroughputTest` 200 任务 958ms）为进程内微基准，不用于 SLO 承诺。
