---
topic-id: event-driven-architecture
stage: L-P4
status: draft
target-level: L5
evidence: theory
env: 概念专题；交易项目 T-P2 用 Outbox 事件（未接真实 MQ）
prerequisites:
  - ../README.md
  - ../../04-distributed-system/distributed-transaction/outbox-transaction-messages.md
  - ../../04-distributed-system/message-reliability/message-reliability-idempotent-consume.md
updated: 2026-12-22
---

# 事件驱动架构：事件设计、投递与最终一致

## 学习目标

能区分事件通知/事件携带状态（Event Notification vs Event-Carried State Transfer）与事件溯源，能设计事件契约（版本、幂等键、顺序），能说明事件驱动的最终一致边界与排障难点。

## 前置检查

1. 事件驱动与请求-响应模式各自的适用场景？
2. 事件通知 vs 事件携带状态的区别？消费方要不要回查？
3. 事件 schema 如何演进（新增/删除字段）而不破坏消费方？
4. 事件乱序/重复时消费方如何处理？
5. 事件驱动下「业务流程是否完成」如何观测与排障？

## 原理与架构

- **模式**：
  - Event Notification：事件只含 ID/类型，消费方回查源服务（耦合回查但契约轻）；
  - Event-Carried State Transfer：事件携带足够状态，消费方本地存副本（低延迟但数据冗余/需处理乱序）；
  - Event Sourcing：以事件为唯一真相，状态由重放事件得到（强审计，复杂度高）；
  - CQRS 常与事件驱动搭配（见 [CQRS](../cqrs/cqrs-read-write-model.md)）。
- **契约设计**：事件 ID、类型、版本（schemaVersion）、时间、聚合 ID、payload；向后兼容演进（只加可选字段，不删改语义）；契约测试/registry。
- **可靠性**：生产端 Outbox（与业务同事务）；Broker 持久化；消费端幂等（事件 ID 去重）+ 重试 + 死信（见 04 专题）。
- **顺序**：按聚合 ID 分区保序；消费端用版本号/状态机拒绝乱序旧事件。
- **最终一致**：读方可能短时间读到旧状态；需业务容忍或读己之写（本地缓存/版本等待）。
- **排障**：事件流可追踪（事件 ID 贯通链路）、死信/积压监控、事件重放工具；缺少这些时排障很难。

```mermaid
flowchart LR
  A[聚合写本地事务] --> O[Outbox]
  O -->|投递| B[(Broker)]
  B --> C1[消费者1 幂等]
  B --> C2[消费者2 幂等]
  C1 --> P[读模型/通知]
```

## 源码定位

概念专题；未核对具体 Broker 源码。

## 最小实现

- 交易项目 T-P2：Outbox 事件（OrderCreated/OrderPaid）与消费端幂等（`consumed_event`），真实 MySQL 8.0.45 验证投递失败退避/死信/重复消费；尚未接真实 MQ（`MessageSink` 日志实现）。见 [交易验证报告](../../10-projects/project-01-trading-platform/verification.md)。
- 消息可靠性机制见 [消息可靠性](../../04-distributed-system/message-reliability/message-reliability-idempotent-consume.md)；Outbox 决策见 [ADR-004](../../decisions/ADR-004-transaction-consistency.md)。

## 业务场景

- 适用：跨模块/跨服务通知、订单-库存-支付解耦、审计与重放需求。
- 不适用：需要强同步返回结果且延迟极敏感的操作（事件驱动是异步的）；简单本地调用不必引入 MQ。
- 规模：分区数、积压监控、事件保留时长；事件量大时需归档/清理。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 事件重复 | 重复副作用 | 消费幂等键 |
| 事件乱序 | 状态错乱 | 分区保序/版本号拒绝旧事件 |
| 事件丢失 | 数据不一致 | Outbox + 重试 + 死信 + 对账 |
| schema 不兼容 | 消费方解析失败 | 版本化 + 兼容演进 + 契约测试 |
| 积压 | 延迟增大 | 监控 + 扩容消费者 |
| 链路难追踪 | 排障难 | 事件 ID 贯穿 + 追踪/日志 |

## 性能

异步解耦可削峰；代价是最终一致延迟。未实测，不写吞吐数据。

## 方案权衡

| 方案 | 耦合 | 一致性 | 复杂度 | 适用 |
|---|---|---|---|---|
| 同步调用 | 高 | 强（单事务） | 低 | 强一致/简单链路 |
| 事件通知 | 低 | 最终 | 中 | 解耦通知 |
| 事件携带状态 | 最低 | 最终（本地副本） | 中高 | 高并发读 |
| 事件溯源 | 低 | 最终 + 可重放 | 高 | 审计/金融 |

## 项目映射

- [交易项目](../../10-projects/project-01-trading-platform/README.md)：Outbox 事件 + 消费幂等（T-P2）。
- [调度项目](../../10-projects/project-02-distributed-scheduler/README.md)：任务结果事件可异步通知（规划）。

## 验收

- 资产：draft + 交易 T-P2 真实 MySQL 测试证据（未接真实 MQ）。
- 个人：能设计事件契约与幂等/顺序/乱序处理，并说明最终一致边界。

## 演进与复盘

遗留：未接真实 MQ 做事件流端到端验证；未做事件 schema 演进/契约测试实验。
