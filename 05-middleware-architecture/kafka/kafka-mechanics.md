---
topic-id: kafka-mechanics
stage: L-P2
status: draft
target-level: L4
evidence: theory
env: "Kafka 概念与学习路线；本轮未启动 Kafka 集群，未运行压测"
prerequisites:
  - ../README.md
  - ../../00-governance/version-policy.md
  - ../../13-resources/official-docs.md
  - ../../decisions/ADR-002-kafka-research-priority.md
updated: 2026-12-18
---

# Kafka 核心机制：从日志到消费者组与治理

> 项目根目录名为 KafkaJAVA，本专题作为消息中间件核心深挖内容建设。当前为 `draft`（理论/资料级），**不是**已验证实现或生产容量结论；具体版本与实验按 [版本政策](../../00-governance/version-policy.md) 后补。

## 学习目标

形成 Kafka 完整学习路径：存储模型 → 生产者 → 消费者组 → 副本与选举 → 事务边界 → 故障与容量治理，并能用实验预测行为。

## 前置检查

1. topic/partition/offset 如何决定并行度与顺序？
2. ISR、min.insync.replicas、ack 如何共同影响写入可靠性？
3. consumer group rebalance 什么情况下会触发？可能造成什么暂停或重复？
4. Kafka 事务与业务数据库事务边界在哪里？它保证端到端恰好一次吗？
5. 消费积压时如何判断是分区数、消费者数还是单条处理慢？

## 原理与架构

Kafka 以分区日志存储：每个 partition 有序、追加写、offset 标识位置；replica 提供冗余，leader 负责读写，ISR 跟踪同步副本。生产者 batching/压缩/ACK 决定吞吐与可靠性权衡；消费者组按分区分配，rebalance 会改变分配并影响 offset 提交语义。KRaft 用 controller quorum 取代 ZooKeeper 做元数据管理（具体版本支持矩阵需核对）。

```mermaid
flowchart LR
    P[Producer] -->|batch/acks| L[Partition Leader]
    L --> F[Follower Replicas / ISR]
    L --> C[Consumer Group]
    C --> O[Offset Commit]
    C --> B[业务处理/幂等]
    Ctrl[Controller / KRaft Quorum] -.元数据.-> L
```

## 源码定位

本轮没有 Kafka 源码/版本，因此不写具体类行号。后续选定版本后补充：log segment 写入、replica fetcher、group coordinator、rebalance 路径，并以本机源码/官方文档核对。

## 学习路线与实现任务

- [ ] P1 存储模型：partition、segment、index、compaction/retention
- [ ] P2 生产者：batch、linger、compression、acks、idempotent producer
- [ ] P3 消费者：group、rebalance、offset 提交、isolation level
- [ ] P4 可靠性与故障：ISR、leader election、unclean leader 风险
- [ ] P5 事务与边界：transactional producer、read_committed、与 DB Outbox 对比
- [ ] P6 性能治理：分区容量、磁盘/网络、吞吐与端到端 P99 压测
- [ ] P7 与 RocketMQ 场景比较（见 [middleware-selection](../middleware-selection/README.md)）

## 业务场景

- 适用：高吞吐日志/事件流、分区顺序要求、多消费者组独立消费、可保留重放。
- 不适用：需要原生任意延迟消息时直接依赖 Kafka 需评估替代/自建方案；强事务关联业务库需设计 Outbox/幂等。
- 规模假设：分区数与消费者并行度需匹配；分区过多会增加元数据/文件句柄与 rebalance 成本。

## 故障与边界

| 故障 | 表现 | 处理 |
|---|---|---|
| Broker/Leader 故障 | 写入失败或切换延迟 | 多副本、合理 ack/min.insync.replicas、监控 under-replicated |
| 重复消费 | 业务重复或多次处理 | 消费端幂等（唯一键/状态机） |
| Rebalance | 消费暂停、重复/偏移 | 合理 session/heartbeat、静态成员/协作式协议按版本评估 |
| 消费积压 | lag 上升、延迟 | 扩容消费者、按分区上限、批量/异步优化 |
| 磁盘打满 | 写入失败或清理阻塞 | retention/配额告警、容量规划 |
| 乱序 | 同 key 跨分区/重试 | 同 key 同分区、顺序与重试策略统一 |

## 性能

待测指标：生产 P99、消费 lag、端到端延迟、磁盘吞吐、ISR 抖动、rebalance 次数。当前**无压测数据**，不能写“百万级 QPS”；需用实际硬件、副本数、ack 模式测出容量。

## 方案权衡

| 方案 | 收益 | 代价 | 边界 |
|---|---|---|---|
| Kafka | 高吞吐、持久日志重放、分区并行 | 运维与分区/rebalance 复杂 | 适合事件流/日志 |
| RocketMQ | 原生延迟/事务消息语义较契合业务 | 生态与吞吐取舍 | 适合交易业务消息场景 |
| Kafka + Outbox/幂等消费 | 解耦 DB 事务与 Kafka | 增加重复处理与表维护 | 不能宣称端到端恰好一次 |

对比细节见 [middleware-selection](../middleware-selection/README.md)；生产选型必须登记 ADR，不因目录名直接绑定。

## 项目映射

- [交易项目](../../10-projects/project-01-trading-platform/README.md)：订单/支付事件若选 Kafka，需要 Outbox + 消费幂等 + 对账。
- [调度项目](../../10-projects/project-02-distributed-scheduler/README.md)：任务分发/状态事件可评估 Kafka。
- [性能实验室 E10](../../10-projects/project-04-performance-lab/e10-kafka-backlog/README.md)：积压与分区并行（已运行 PASS，Kafka 4.1.2 单节点 KRaft）。
- [性能实验室 E13](../../10-projects/project-04-performance-lab/e13-kafka-replicas/README.md)：多副本与 broker 宕机演练（已运行 PASS，3 节点 KRaft：rf=3、ISR 收缩/leader 切换、`acks=all` 仍可写、消息不丢、重启后 ISR 恢复 3）。
- 交易项目 T-P3：[ADR-008](../../decisions/ADR-008-message-broker-selection.md) 已落地 KafkaMessageSink / KafkaEventConsumer。

## 验收

- 资产：`python tools/check_repository.py` 检查本文元数据、链接；`tools/knowledge_metrics.py` 统计为 draft。
- 实验：E10（分区/消费并行）与 E13（多副本/宕机）均已真实运行 PASS；本文仍为 draft（未逐条核对 Kafka 源码），不标 experimentally-verified。
- 个人：能画出分区/副本/消费者组关系并解释 rebalance/重复/积压的取舍；完成一个真实集群实验后再升 L4。

## 演进与复盘

规模增长先看分区/磁盘/网络/consumer lag；迁移到 KRaft 或调整副本需版本核对和滚动验证。回退：保留旧 topic 与消费者版本；数据重放需隔离。遗留：Kafka 版本 ADR、E10 实验环境、官方版本矩阵核对。
