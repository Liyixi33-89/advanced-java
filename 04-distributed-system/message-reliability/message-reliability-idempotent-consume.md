---
topic-id: message-reliability-idempotent-consume
stage: L-P3
status: draft
target-level: L4
evidence: theory + experiment
env: 概念与 Outbox/消费幂等模型；实验 E10/E11、交易项目 T-P2
prerequisites:

  - ../README.md
  - ../idempotency/idempotency-key-dedupe.md
  - ../../05-middleware-architecture/kafka/kafka-mechanics.md
updated: 2026-12-22
---

# 消息可靠性：不丢、不重复与幂等消费

## 学习目标

能解释消息「至少一次」语义下生产端、Broker、消费端各环节如何防丢与防重复，能设计消费幂等、重试与死信，并能说明「恰好一次」的边界。

## 前置检查

1. 发送成功但 Broker 未持久化/主从未同步会丢吗？ACK 如何影响？
2. 消费端拉取后未提交 offset 就宕机，重启后会发生什么？
3. 重试队列与死信的目的是什么？为什么不能无限重试？
4. 消费幂等用什么键？重复消息可能产生什么副作用？
5. 顺序消息与并发消费如何取舍？

## 原理与架构

- **生产端**：同步发送/重试、ACK 级别（all/quorum）、幂等 producer（去重）或业务 Outbox 保证不丢。
- **Broker**：持久化（落盘/副本）、ISR/副本同步、`min.insync.replicas` 平衡可靠性与可用性。
- **消费端**：手动 ACK/offset 提交在业务成功后；失败重试；幂等键去重；死信队列兜底人工。
- **语义**：至少一次（常见）→ 业务幂等后等价「恰好一次」效果；端到端恰好一次很难，不能只靠 MQ。
- **顺序**：同 key 同分区可保序；重试与并发会破坏顺序，需要业务状态机/版本号处理。

```mermaid
flowchart LR
  P[Producer/Outbox] -->|ACK/重试| B[Broker 副本/ISR]
  B -->|至少一次| C[Consumer]
  C --> D{幂等键已处理?}
  D -->|否| E[执行业务 + 记录]
  D -->|是| F[跳过/返回首次结果]
  E --> G[提交 offset]
  E -->|失败| H[重试队列→死信]
```

## 源码定位

本轮未核对 Kafka/RocketMQ 源码；机制以 E10 实验（分区/消费者组）与官方文档为准。

## 最小实现

- [E10 Kafka 消费积压](../../10-projects/project-04-performance-lab/e10-kafka-backlog/README.md)：3 分区 300 条，单消费者 ~11s、3 消费者 ~4.2s（验证分区并行提升消费能力，不是可靠性证明）。
- [E11 分布式故障](../../10-projects/project-04-performance-lab/e11-distributed-faults/README.md)：响应丢失后用同一幂等键重试不重复扣款。
- 交易项目 T-P2 `OutboxDispatcher`/`OutboxConsumer`（真实 MySQL 8.0.45 验证）：投递失败退避重试、5 次进死信、`consumed_event(event_id)` 幂等消费、重复消费不产生二次通知。见 [TradingOutboxFaultTest](../../10-projects/project-01-trading-platform/verification.md)。

## 业务场景

- 适用：订单事件、支付结果通知、库存变更、任务执行结果同步。
- 不适用：需要强一致同步返回的写操作，不要用异步消息绕开事务。
- 规模：分区数决定消费并行上限；积压需扩容消费者并优化单条处理。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 发送成功但副本未同步 | 主库故障丢消息 | ACK all + min.insync.replicas |
| 消费后未提交 offset 宕机 | 重复消费 | 消费幂等键 |
| 重试无退避 | 放大流量/雪崩 | 退避 + 限次 + 死信 |
| 死信无人处理 | 数据缺失 | 告警 + 人工/补偿重放 |
| 并发/重试乱序 | 状态错乱 | 状态机/版本号拒绝非法流转 |

## 性能

E10 展示分区并行对消费耗时的影响（单消费者 ~11s → 3 消费者 ~4.2s，本机 30ms/条模拟）；不代表生产吞吐上限。可靠性与性能需权衡（ACK/副本更多更慢）。

## 方案权衡

| 方案 | 可靠性 | 开销 | 适用 |
|---|---|---|---|
| Outbox + 幂等消费 | 高（不丢、可重放） | 自建投递/表增长 | 业务最终一致 |
| 事务消息 | 高（绑定 MQ） | 依赖 MQ 事务能力 | 使用支持的 MQ |
| 直接发 MQ 不重试 | 中 | 低 | 允许丢的非核心 |

## 项目映射

- [交易项目](../../10-projects/project-01-trading-platform/README.md) T-P2 是主要实现载体（Outbox 投递/重试/死信/消费幂等）。
- [调度项目](../../10-projects/project-02-distributed-scheduler/README.md) 执行结果同步可复用。

## 验收

- 资产：E10/E11 及交易 T-P2 测试已 PASS（机制/单机/真实 MySQL）；本文 draft。
- 个人：能画出至少一次语义下防丢/防重复方案，并解释死信与幂等键设计。

## 演进与复盘

遗留：真实 MQ 端到端已接 Kafka（交易 T-P3，ADR-008）；E13 已验证 broker 宕机/副本同步（3 节点 KRaft，rf=3、`min.insync.replicas=2`：宕机期间 `acks=all` 仍写、消息不丢、重启后 ISR 恢复）。未做：RocketMQ 对比、真实网络分区、`acks=1/0` 丢数据对比、事务消息回查。
