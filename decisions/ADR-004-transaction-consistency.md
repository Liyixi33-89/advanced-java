---
adr: ADR-004
status: accepted
date: 2026-12-21
decided: 2026-12-22
deciders: learning-maintainer
scope: project-01-trading-platform T-P1/T-P2
---

# ADR-004 · 交易项目跨服务一致性方案

## 上下文

交易项目需要「下单写订单 + 通知库存/券」以及「支付成功后更新订单」，跨模块/服务最终一致。T-P1/T-P2 已实现并验证。

## 约束与目标

- 不允许用 2PC/XA 作为主链路（性能/阻塞风险）。
- 本地业务数据强一致；跨边界最终一致 + 补偿可验证。
- 需要能注入重复投递、消息丢失、消费端宕机。

## 候选方案

| 方案 | 收益 | 代价 | 风险 | 不适用条件 |
|---|---|---|---|---|
| Outbox + 轮询投递 + 消费幂等（本决策） | 与 MQ 解耦、可重放、T-P2 已验证 | 自建投递器、表增长 | 积压/重复 | 极低延迟要求 |
| MQ 事务消息（RocketMQ） | 半消息+回查，少自研 | 绑定 MQ 实现 | 回查失败 | 更换 MQ |
| TCC | 强可控 | 三接口/空回滚/悬挂 | 侵入大 | 无预留资源场景 |
| Seata AT/XA | 简单接入 | 全局锁、性能差 | 协调者阻塞 | 高并发主链路 |

## 决策

采用 **Outbox + 轮询投递 + 消费端幂等** 作为主方案。

T-P2 已落地：

- `outbox_event` 与业务表同本地事务写入；`OutboxDispatcher` 扫描 `status=0` 事件并通过 `MessageSink` 投递；
- 投递失败按退避重试（`retry_count`、`next_retry_at`），达到 `maxRetries` 进入死信 `status=3`；
- `OutboxConsumer` 以 `consumed_event(event_id)` 唯一键幂等消费，重复消费不产生二次副作用；
- 预占超时由 `StockReserveExpiryService` 取消订单并释放库存（已支付订单不释放）；
- `ReconService` 输出差异到 `recon_diff`（唯一键防重）。

## 优势/代价

优势：不依赖特定 MQ、可补偿可观察、T-P2 已在真实 MySQL 验证。代价：需投递器/清理任务，需严格消费幂等。

## 风险与回退

风险：Outbox 表积压、重复消费、死信人工处理。回退：改为事务消息或同步调用（仅低流量）。

## 验证

T-P2 证据（真实 MySQL 8.0.45）：

- `TradingOutboxFaultTest` 8 项通过：投递并标记已发送、失败退避重试 5 次进死信、投递异常不崩溃、重复消费幂等、支付回调后 OrderPaid 事件一次、过期预占释放库存、已支付订单不被释放、对账差异可重复记录。
- 全部测试：`Tests run: 19, Failures: 0, Errors: 0`（`mvn -o -B -f 10-projects/project-01-trading-platform/pom.xml test`）。

## 状态

accepted（2026-12-22，T-P2 实现并验证后评审确认；真实 MQ 接入时另开 ADR 评估事务消息对比）。
