---
topic-id: case-outbox-vs-rocketmq-tx
stage: L-P5
status: draft
target-level: L5
evidence: experiment + theory
env: MySQL 8.0.45 / Kafka 4.1.2 KRaft / RocketMQ 5.3.1 / JDK 21
prerequisites:

  - ../README.md
  - ../../04-distributed-system/distributed-transaction/outbox-transaction-messages.md
updated: 2026-12-24
---

# 案例：本地事务一致性——Outbox 与 RocketMQ 事务消息的对比落地

> 证据类型：实验（E15 真实 RocketMQ 事务消息、E13 Kafka 多副本）+ ADR。**不是**生产经验。

## 背景与约束

交易项目需要把「订单写入」与「消息投递」保持一致（不能丢消息、不能重复扣款）。可选两条路：

1. **Outbox 表 + 异步投递**（当前实现，ADR-004/008）；
2. **RocketMQ 事务消息**（半消息 + 本地事务回查）。

## 证据来源

| 结论 | 证据 | 类型 |
|---|---|---|
| RocketMQ 事务消息 COMMIT 后消费端收到；ROLLBACK 后收不到（半消息不可见） | E15 断言 `txCommitReceived` / `txRollbackNotReceived` | 实验 |
| UNKNOWN → Broker 回查 `checkLocalTransaction`（checkCount=1）→ 确认 COMMIT 收到、ROLLBACK 收不到 | E15 断言 `txCheckCommitReceived` / `txCheckRollbackNotReceived` | 实验 |
| Kafka 3 节点 rf=3、ISR 收缩/恢复、broker 宕机不丢消息（acks=all） | E13（`verify-e13-kafka-replicas.ps1`） | 实验 |
| Outbox 重试、指数退避、死信、重复消费幂等、对账 | T-P2 故障测试（真实 MySQL） | 实验 |

## 方案对比（基于实测）

| 维度 | Outbox + Kafka（当前） | RocketMQ 事务消息（E15 实测） |
|---|---|---|
| 语义 | 本地事务写业务表 + outbox 表；投递器异步发送 | 半消息 + 本地事务执行 + Commit/Rollback + 回查 |
| 实现复杂度 | 需 outbox 表、投递器、重试、幂等消费、对账 | 框架内置半消息与回查，需实现 `TransactionListener` |
| 丢消息风险 | outbox 未投递前仅在 DB，投递失败靠重试 | 半消息先落 broker，提交后才可见 |
| 运维 | 只需 Kafka（KRaft 单节点即可） | 需 NameServer + Broker（E15 用 9876/10911） |
| 可测试性 | 可单测（T-P2 故障测试） | 需真实 Broker 才能测回查（E15 用 3s/4s 缩短间隔） |
| 已验证 | T-P2 + E13 | E15（单机 ASYNC_MASTER，未验主从/性能） |

## 决策与理由

**继续使用 Outbox + Kafka**（ADR-008 追记已记录）：

- Outbox 已满足最终一致且可测试（T-P2 故障测试覆盖重试/死信/幂等/对账）；
- RocketMQ 事务消息语义虽原生，但引入 NameServer/Broker 运维成本，且交易链路已有 Kafka（E13 验证多副本语义）；
- E15 作为对比知识保留——需要「半消息 + 回查」语义时再评估。

## 代价与回退

- 代价：Outbox 需要自维护投递器与重试，存在「投递延迟」窗口（最终一致）。
- 回退/切换：`MessageSink` 抽象可替换为 RocketMQ Producer（ADR-008 追记）；切换需重写投递器并补 Broker 运维。

## 复盘

- **做对**：先选更简单、可测试的方案；用 E15 补齐对比知识而不是拍脑袋选型。
- **遗留**：E15 未验证 RocketMQ 主从/性能；Outbox 投递延迟与补偿窗口未量化；Kafka 消费组 rebalance 未测。

## 关联

- [E15 RocketMQ 事务消息](../../10-projects/project-04-performance-lab/e15-rocketmq-transaction/verification.md)
- [E13 Kafka 多副本](../../10-projects/project-04-performance-lab/e13-kafka-replicas/verification.md)
- [交易项目](../../10-projects/project-01-trading-platform/README.md)、[ADR-004](../../decisions/ADR-004-transaction-consistency.md)、[ADR-008](../../decisions/ADR-008-message-broker-selection.md)
