# 配置中心 SLO / SLI 定义

> 状态：**定义（draft）**；指标已通过 `/actuator/prometheus` 暴露并真实抓取（E27），
> 但本仓库**未**部署告警通道（Alertmanager）与长期存储，SLO 数值为**目标**，不是实测达成率。

## 服务边界

- 服务：`config-governance`（配置中心，端口 8081）
- 关键依赖：MySQL（配置/版本/快照/审计）、Redis（Pub/Sub 广播，可选）
- 客户端：业务服务通过 `/api/configs/pull` 全量拉取 + `/api/configs/listener` 长轮询

## SLI（指标定义，全部来自 /actuator/prometheus）

| SLI | PromQL 表达式 | 说明 |
|---|---|---|
| 可用性 | `up{job="config-governance"}` | 抓取成功=1 |
| 读取延迟 | `histogram_quantile(0.99, sum(rate(http_server_requests_seconds_bucket{uri="/api/configs/pull"}[5m])) by (le))` | pull P99 |
| 长轮询挂起数 | `config_longpoll_active` | 当前挂起连接 |
| 长轮询超时率 | `sum(rate(longpoll_timeout_total[5m])) / clamp_min(sum(rate(longpoll_started_total[5m])),1)` | 超时/开始 |
| 版本追赶速率 | `sum(rate(longpoll_catch_up_total[5m]))` | 客户端落后触发 catchUp |
| 发布成功 | `sum(rate(publish_count_total[5m]))` | 发布次数 |
| Redis 广播失败 | `sum(rate(redis_publish_failed_total[5m]))` | 跨实例通知降级 |
| DB 连接池等待 | `hikaricp_connections_pending{application="config-governance"}` | 数据库压力 |

## SLO（目标值，示例口径，未做长期测量）

| SLO | 目标 | 测量窗口 | 错误预算 |
|---|---|---|---|
| 可用性 | ≥ 99.9% | 30 天 | 43.2 分钟/月 |
| pull P99 延迟 | < 200 ms | 30 天 | — |
| 长轮询超时率 | < 10% | 30 天 | — |
| 发布成功率 | ≥ 99.9% | 30 天 | — |
| Redis 广播失败率 | < 0.1% | 30 天 | — |

> **口径说明**：`99.9%` 是常见起点目标，本仓库**没有**真实流量与长期窗口数据，无法计算实际达成率；
> 这里的 SLO 是**指标定义 + 阈值约定**，用于后续接入 Alertmanager/Prometheus 长期存储后测量。

## 告警（与 alerts.yml 对应）

| 告警 | 触发 | 严重度 |
|---|---|---|
| `ConfigCenterDown` | `up == 0` 持续 30s | critical |
| `ConfigLongPollHigh` | `config_longpoll_active > 1600` 1m | warning |
| `ConfigLongPollTimeoutRatioHigh` | 超时率 > 50% 2m | warning |
| `ConfigVersionCatchUpHigh` | catchUp 速率 > 5/s 5m | warning |
| `ConfigRedisPublishFailed` | `redis.publish_failed` 增长 1m | warning |
| `ConfigDbPoolPending` | `hikaricp_connections_pending > 0` 1m | warning |

## 错误预算策略（示例）

- 预算充足（> 50%）：可正常发布变更；
- 预算消耗 > 50%：冻结非必要发布，先排查；
- 预算耗尽：仅允许修复类发布。

## 边界与未做

- 未部署 Alertmanager / 告警通知渠道（邮件/钉钉/企业微信）；告警规则仅通过 `promtool check rules` 语法校验。
- 未做长期存储与查询（Prometheus 本地数据未保留）；SLO 达成率为目标值而非实测。
- 压测（E25）为单机微基准，不用于 SLO 承诺。
- `prometheus.yml` 的 `basic_auth.password_file` 指向本机演示文件，生产应使用 secret 管理（K8s Secret / Vault）。
