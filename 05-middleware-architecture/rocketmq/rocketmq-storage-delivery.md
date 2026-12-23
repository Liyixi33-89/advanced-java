---
topic-id: rocketmq-storage-delivery
stage: L-P3
status: draft
target-level: L4
evidence: theory
env: 概念专题；未安装 RocketMQ；Kafka 4.1.2 KRaft 实验见 E10
prerequisites:
  - ../README.md
  - ../kafka/kafka-mechanics.md
  - ../../04-distributed-system/message-reliability/message-reliability-idempotent-consume.md
updated: 2026-12-22
---

# RocketMQ：存储模型、投递语义与事务消息

## 学习目标

能说清 RocketMQ 的 CommitLog/ConsumeQueue/IndexFile 存储结构、消费模式（集群/广播）、重试与死信队列、事务消息（半消息+回查）机制，并能与 Kafka 做对比选择。

## 前置检查

1. RocketMQ 的 CommitLog 与 ConsumeQueue 各存什么？为什么消费快？
2. 集群消费与广播消费的区别？消费位点在哪？
3. 消费失败重试机制是什么？死信队列怎么产生、怎么处理？
4. 事务消息的「半消息 + 回查」流程是什么？能保证什么、不能保证什么？
5. RocketMQ 与 Kafka 在什么场景选哪个？

## 原理与架构

- **存储模型**：
  - `CommitLog`：所有消息顺序追加写（单一文件组），顺序 IO 高吞吐；
  - `ConsumeQueue`：每个 Topic+Queue 的索引文件（偏移/大小/tag hash），消费按逻辑队列顺序读；
  - `IndexFile`：按消息 key 的哈希索引，用于查询。
- **投递语义**：至少一次；消费失败返回 `RECONSUME_LATER` 进入重试队列（`%RETRY%`），重试 16 次仍失败进死信队列（`%DLQ%`），需人工处理。
- **消费模式**：集群消费（同组平分队列，位点在 Broker 的 `ConsumerOffset`）、广播消费（每个消费者全量）。
- **顺序消息**：按 MessageQueue 顺序发送 + 顺序消费（`MessageListenerOrderly`）；重试会阻塞队列。
- **事务消息**：生产者先发半消息（对消费者不可见）→ 执行本地事务 → 提交/回滚；若未收到提交且回查，Broker 回查本地事务状态（需实现 `checkLocalTransaction`）。
- **事务消息边界**：保证「本地事务与消息发送最终一致」，不保证消费者幂等，消费端仍需幂等（见 04 幂等专题）。
- **高可用**：NameServer 无状态（路由信息）、Broker 主从（同步复制/异步复制）、DLedger/RocketMQ 5 的 Controller 模式。
- **与 Kafka 对比**：Kafka 分区+副本+ISR、消费组、基于磁盘顺序写与 zero-copy；RocketMQ 队列化、事务消息与延迟消息内置、国内商用生态多。

```mermaid
sequenceDiagram
  participant P as Producer
  participant B as Broker
  participant L as LocalTx
  participant C as Consumer
  P->>B: 发送半消息
  B-->>P: 发送成功(half message 不可见)
  P->>L: 执行本地事务
  P->>B: COMMIT/ROLLBACK
  B->>C: 可见后投递
  B->>P: 超时未提交 → 回查
```

## 源码定位

概念专题；未安装 RocketMQ、未核对源码（版本待选型，遵循版本政策）。

## 最小实现

- RocketMQ 提交、回滚与回查见 [E15](../../10-projects/project-04-performance-lab/e15-rocketmq-transaction/verification.md)；该实验不验证生产者重启后的事务恢复。消息积压/消费者组实验见 [E10 Kafka](../../10-projects/project-04-performance-lab/e10-kafka-backlog/README.md)（Kafka 4.1.2 KRaft，3 分区 300 条：单消费者 ~11s、3 消费者 ~4.2s）。
- 交易项目 T-P2 用 `MessageSink` 抽象（当前日志实现）+ Outbox 重试/死信，未接真实 MQ；见 [交易验证](../../10-projects/project-01-trading-platform/verification.md)。

## 业务场景

- 适用：订单事件、支付通知、延迟消息（超时未支付关闭）、分布式事务消息。
- 不适用：日志流/大数据管道（Kafka 更常用）；低延迟极短消息（需评估）。
- 规模：Queue 数决定消费并行度；Broker 存储与磁盘容量决定保留时长。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 消费失败无限重试 | 阻塞/重复 | 重试上限 → 死信 + 人工/补偿 |
| 死信无人消费 | 数据缺失 | 告警 + 死信重放工具 |
| NameServer 故障 | 无法发现路由 | 多 NameServer 地址 |
| 异步复制主库宕机 | 丢消息 | 同步复制/DLedger |
| 事务回查实现缺失 | 半消息悬挂 | 实现 checkLocalTransaction |
| 消费端重复（重试/重平衡） | 重复副作用 | 消费幂等 |

## 性能

RocketMQ 顺序写 CommitLog 吞吐高；Kafka 分区并行与零拷贝也在高吞吐场景常见。未实测，不写对比吞吐数字（E10 仅是 Kafka 本地分区消费实验）。

## 方案权衡

| 方案 | 收益 | 代价 | 适用 |
|---|---|---|---|
| RocketMQ | 事务/延迟消息内置、运维文档成熟 | 需维护 Broker/NameServer | 业务消息、国内生态 |
| Kafka | 高吞吐、分区并行、流生态；支持 Kafka 内部事务性写入与消费位点提交 | 不提供 RocketMQ 半消息的外部本地事务回查模型，不能由 Kafka 事务直接覆盖业务数据库 | 日志/数据管道/高吞吐 |
| Outbox + 日志 sink（当前交易 T-P2） | 不依赖 MQ、可测试 | 需自建投递与运维 | 学习/最终一致 |

## 项目映射

- [交易项目](../../10-projects/project-01-trading-platform/README.md)：Outbox 投递器可替换为 RocketMQ 生产者（需新 ADR）。
- [调度项目](../../10-projects/project-02-distributed-scheduler/README.md)：任务结果事件可接 MQ（规划）。

## 验收

- 资产：draft（理论）+ E10 Kafka 实验 + E15 RocketMQ 事务消息实验（PASS）。
- 个人：能讲清 CommitLog/ConsumeQueue/事务消息回查，并给出与 Kafka 的选型理由。

## 演进与复盘

E15 已在真实 RocketMQ 5.3.1（NameServer 9876 + Broker 10911）验证：

- 普通消息投递/消费正常；
- 事务消息 COMMIT 后消费端收到；ROLLBACK 后消费端收不到（半消息不可见）；
- UNKNOWN → Broker 回查 `checkLocalTransaction`（实测 checkCount=1）→ 回查确认 COMMIT 则收到、确认 ROLLBACK 则不收到。
- 与 Kafka 的差异见 [E15 README](../../10-projects/project-04-performance-lab/e15-rocketmq-transaction/README.md) 对比表；选型见 [ADR-008](../../decisions/ADR-008-message-broker-selection.md)。

遗留：RocketMQ 主从/多副本/性能/堆积/重试死信未验证；交易项目未接 RocketMQ（当前 Kafka 实现 MessageSink，可替换）。
