# 分布式系统与一致性

> 状态：**正文已建**（8 个专题入口均有 draft 正文）；个人学习与能力验收仍待完成。

## 定位

处理一致性、协调、容灾与故障恢复。与 [03-database-architecture](../03-database-architecture/README.md) 的边界：存储内核在 03，跨节点协议与语义边界在 04；与 [06-system-architecture](../06-system-architecture/README.md) 的边界：机制在此，系统拆分与边界决策在 06。

## 前置

- [阶段计划](../01-roadmap/phase-plan.md) L-P3
- [统一词汇](../00-governance/glossary.md)：幂等、至少一次、恰好一次、Fencing Token、超时
- [版本政策](../00-governance/version-policy.md)

## 学习顺序

1. CAP / BASE / 一致性模型
2. 幂等、去重、状态机
3. Outbox、TCC、Saga、2PC 的适用边界
4. 分布式锁与 Fencing Token（含误释放、网络分区、主从切换）
5. Leader 选举、租约、故障检测与恢复
6. 消息可靠性与服务治理

## 主题索引

| 主题 | 状态 |
|---|---|
| [Outbox 与事务消息](distributed-transaction/outbox-transaction-messages.md) / [CAP、PACELC](consistency-model/cap-pacelc-consistency.md) | draft |
| [分布式锁与 Fencing](distributed-lock/distributed-lock-fencing.md) / [Leader 选举与租约](distributed-coordination/leader-election-lease.md) | draft |
| [分布式 ID](distributed-id/distributed-id-generation.md) / [幂等键与去重](idempotency/idempotency-key-dedupe.md) | draft |
| [消息可靠性](message-reliability/message-reliability-idempotent-consume.md) / [服务治理](service-governance/service-governance-basics.md) / [超时重试与恢复](fault-tolerance/timeout-retry-fault-recovery.md) | draft |

## 本模块 Gate

引用 [质量 Gate](../00-governance/quality-gates.md)。特有验收：能解释超时不确定性、旧任期被存储拒绝、重复执行与外部副作用边界；有双 Leader / 恢复语义实验。

## 关联项目

- [调度平台](../10-projects/project-02-distributed-scheduler/README.md)：选举、租约、任务 attempt、fencing 的唯一实现载体。

## 目录入口（仅索引）

- [distributed-transaction](distributed-transaction/README.md)
- [consistency-model](consistency-model/README.md)
- [distributed-lock](distributed-lock/README.md)
- [distributed-coordination](distributed-coordination/README.md)
- [distributed-id](distributed-id/README.md)
- [idempotency](idempotency/README.md)
- [message-reliability](message-reliability/README.md)
- [service-governance](service-governance/README.md)
- [fault-tolerance](fault-tolerance/README.md)
