---
adr: ADR-008
status: accepted
date: 2026-12-22
decided: 2026-12-22
deciders: learning-maintainer
scope: project-01-trading-platform T-P3 真实 MQ 接入
---

# ADR-008 · 交易项目真实消息中间件选型（Kafka 优先）

## 上下文

交易项目 T-P2 的 Outbox 投递器通过 `MessageSink` 抽象落日志实现（未接真实 MQ）。T-P3 需要接入真实消息中间件，验证「Outbox → Broker → 消费端幂等」端到端链路。

## 约束与目标

- Outbox 语义不变（本地事务写事件、投递可重试/死信）。
- 离线可构建；不引入无法在本地运行的依赖。
- 单机可验证；不宣称多副本/集群可靠性。

## 候选方案

| 方案 | 收益 | 代价 | 风险 | 本机验证条件 |
|---|---|---|---|---|
| Kafka 4.1.2 KRaft（本决策） | 本地已有二进制与 `kafka-clients-4.1.2.jar`；分区并行/消费组成熟；idempotent producer | 需 broker 进程（KRaft 单节点已可） | 单节点非生产集群 | ✅ 实测可跑（9092） |
| RocketMQ 5.3.1 | 事务消息/延迟消息内置 | 本地无已启动的 namesrv/broker；Maven 依赖需补 | 环境未就绪 | ❌ 本轮未验证 |
| 不接 MQ（继续日志 sink） | 零依赖 | 未验证真实 Broker 语义 | 学习目标未达成 | — |

## 决策

采用 **Kafka 4.1.2（KRaft 单节点，本机 127.0.0.1:9092）** 作为 `MessageSink` 的真实实现，通过 `trading.mq.enabled=true` 启用；新增 `KafkaMessageSink`（生产者）与 `KafkaEventConsumer`（消费者，`trading.mq.consumer-enabled=true`）。

- 生产端：`acks=all`、`enable.idempotence=true`、`retries=3`、同步 `get(ackTimeoutMs)`；失败返回 false 交给 `OutboxDispatcher` 重试/死信。
- 事件信封：`{eventId,eventType,aggregateId,payload}`，key=`aggregateId`（同聚合保序）。
- 消费端：手动提交 offset，业务成功后提交，`OutboxConsumer.consume(eventId,...)` 幂等（`consumed_event` 唯一键）。
- 默认关闭（`trading.mq.enabled=false`），既有测试走 `LoggingMessageSink`/测试 `MessageSink`，不受影响。

## 优势/代价

优势：端到端真实验证 Outbox→Kafka→幂等消费；Kafka 客户端已本地 m2 安装（4.1.2）。代价：需本地 broker 进程；单节点 KRaft 不代表生产多副本可用性。

## 风险与回退

风险：broker 不可用 → `KafkaMessageSink.deliver` 返回 false → Outbox 重试/死信（已测）；单节点无副本丢失风险未验证。
回退：`trading.mq.enabled=false` 即回到日志实现，无需改代码。

## 验证

真实 Kafka 4.1.2 KRaft（127.0.0.1:9092）：

- `TradingMqAndLimitTest.kafkaMessageSinkDeliversRealEventAndConsumerReceivesIt`：真实 produce + 真实 KafkaConsumer 消费到事件（校验 eventId/eventType/aggregateId）。
- `TradingMqAndLimitTest.outboxDispatcherDeliversToKafkaAndConsumerIdempotent`：Outbox 投递 → 消费幂等（重复消费只产生 1 条通知）。
- 全部交易测试 `Tests run: 42, Failures: 0, Errors: 0, Skipped: 1`（Skipped 为压测默认跳过）。

## 状态

accepted（2026-12-22，真实 Kafka 4.1.2 验证）。

## 追记：RocketMQ 事务消息对比（E15，2026-12-22）

E15 在真实 RocketMQ 5.3.1 上验证了事务消息（半消息/COMMIT/ROLLBACK/UNKNOWN 回查 checkLocalTransaction 均实测通过），对比结论：

| 维度 | RocketMQ 5.3.1（E15 实测） | Kafka 4.1.2（ADR-008/E13 实测） |
|---|---|---|
| 事务消息 | 原生内置（半消息 + 回查） | 无内置「消息事务+回查」，用 Outbox + 幂等消费替代（ADR-004/008） |
| 半消息不可见 | 已验证（ROLLBACK 后消费端收不到） | 无半消息语义 |
| 回查 | 实测 checkCount=1（COMMIT/ROLLBACK 均触发回查） | 无；靠 Outbox 重试/死信 |
| 副本/容量 | 未验证（单机 ASYNC_MASTER） | E13 验证 rf=3 宕机/ISR/恢复 |

**决策不变**：交易项目继续用 Outbox + 幂等消费（Kafka）作为主方案，不改为 RocketMQ 事务消息（需额外引入 NameServer/Broker 运维，且 Outbox 已满足最终一致 + 可测试）。RocketMQ 事务消息作为对比知识保留（E15）。
