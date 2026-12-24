---
topic-id: outbox-transaction-messages
stage: L-P3
status: experimentally-verified
target-level: L4
evidence: theory + experiment（E15 事务消息 + E21 Saga/TCC）
env: RocketMQ 5.3.1（E15）；MySQL 8.0.45 三库（E21）
prerequisites:

  - ../README.md
  - ../../01-roadmap/phase-plan.md
updated: 2026-12-21
---

# Outbox 与事务消息：本地事务与消息的原子性

## 学习目标

能解释“业务库写成功但消息发送失败/发送成功但业务回滚”的问题，能比较 Outbox、事务消息、2PC/TCC/Saga 的边界与代价，能说明消费端幂等与补偿为何必须存在。

## 前置检查

1. 本地事务提交后 MQ 发送失败，下游会怎样？
2. RocketMQ 事务消息的回查解决什么问题？依赖什么前提？
3. Outbox 表与业务表在同一事务写入后，谁负责投递？投递失败怎么办？
4. MQ 保证“至少一次”时，消费端如何避免重复执行？
5. 为什么说端到端“恰好一次”很难保证？

## 原理与架构

- **问题本质**：本地数据库事务与消息发送是两个系统，无法用一个事务覆盖；直接拼写会产生双写不一致。
- **Outbox**：`业务表 + outbox_event` 同本地事务提交；独立投递器扫描未发送事件并发送；失败重试→死信。投递器可多实例（使用行锁/分片）。
- **事务消息**（RocketMQ）：发送半消息（对消费者不可见）→ 执行本地事务 → commit/rollback → 未确认时 broker 回查本地事务状态。
- **消费端**：MQ 通常至少一次投递 + 重平衡可能重复；必须用业务唯一键/幂等表/状态机保证副作用不重复。
- **边界**：Outbox 和事务消息只解决“消息不丢、不凭空发”，不保证外部副作用恰好一次（支付、短信仍需幂等）。

```mermaid
sequenceDiagram
  participant S as 业务服务
  participant DB as 本地DB
  participant D as Outbox投递器
  participant MQ as MQ
  participant C as 消费端
  S->>DB: TX: 写业务 + 写 outbox_event
  D->>DB: 扫描 status=0
  D->>MQ: 发送事件
  MQ->>C: 至少一次投递
  C->>C: 按 event_id 幂等处理
  D->>DB: 更新 status=已发送
```

## 源码定位

本轮未核对 RocketMQ 事务消息源码；以官方设计文档为准（见 [official-docs](../../13-resources/official-docs.md)，未联网逐条核对）。

## 最小实现

当前无 Outbox 实验。计划在临时 MySQL + 本地模拟 MQ 做：业务提交后 kill 投递器再恢复、重复投递消费端幂等；未做前不写 PASS。

## 业务场景

- 适用：订单创建→库存扣减/券核销、支付成功→订单更新、任务调度→执行记录。
- 不适用：同一库内可用本地事务完成的强一致操作（无需引入消息）。
- 规模：Outbox 表膨胀需归档；投递延迟需监控。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 业务提交后投递器宕机 | 事件滞留 | 扫描重试 + 告警 |
| 投递成功但状态更新失败 | 重复投递 | 消费端幂等 + 去重 |
| 事务消息回查失败 | 半消息悬挂 | 回查业务表唯一键 |
| 消息乱序 | 状态机非法 | 版本号/状态机拒绝 |
| 死信 | 持续失败 | 告警 + 人工重放 |

## 性能

Outbox 扫描会带来 DB 读压力；需批量/索引（status,next_retry_at）；未实测。

## 方案权衡

| 方案 | 一致性 | 性能 | 复杂度 | 适用 |
|---|---|---|---|---|
| 2PC/XA | 强 | 差 | 中 | 小范围强一致 |
| Outbox | 最终一致 | 好 | 中 | 通用最终一致 |
| 事务消息 | 最终一致 | 好 | 低（绑定MQ） | 使用支持事务消息的MQ |
| TCC | 最终一致 | 中 | 高 | 资源预留明确 |
| Saga | 最终一致 | 中 | 高 | 长流程补偿 |

## 项目映射

- [交易项目](../../10-projects/project-01-trading-platform/README.md) 订单/库存/券最终一致使用 Outbox + 幂等消费；ADR 记录选型。
- [调度项目](../../10-projects/project-02-distributed-scheduler/README.md) 任务事件/执行记录投递同样适用。

## 验收

- 资产：draft（理论）+ E15（RocketMQ 事务消息）+ E21（Saga/TCC 对比，均已 PASS）。
- 个人：能说明 Outbox 与事务消息各自的失败场景、补偿路径，并解释为何不能宣称端到端恰好一次。

## 演进与复盘

E21 已在真实 MySQL（三个独立库）验证 Saga 与 TCC 的必答问题：

- Saga：正向三步成功；payment 失败后逆序补偿（取消订单 + 释放库存）；补偿幂等（重复释放结果不变）；
- TCC：Try 预占 → Confirm 确认；失败 Cancel 释放预占；**空回滚**（未 Try 时 Cancel 幂等忽略）；**悬挂**（Cancel 先执行后迟到的 Try 被拒）。
- 对比结论见 [E21 README](../../10-projects/project-04-performance-lab/e21-saga-tcc/README.md)：Saga 无预留、靠补偿；TCC 有预占、隔离更好但需处理空回滚与悬挂；两者都只是最终一致。证据见 [E21 verification](../../10-projects/project-04-performance-lab/e21-saga-tcc/verification.md) 与 [E15 verification](../../10-projects/project-04-performance-lab/e15-rocketmq-transaction/verification.md)。

遗留：需做真实网络分区/并发冲突下的 Saga 与 TCC；需要选型 ADR。
