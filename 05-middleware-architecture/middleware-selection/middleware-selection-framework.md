---
topic-id: middleware-selection-framework
stage: L-P3
status: draft
target-level: L4
evidence: theory
env: 概念专题；仓库已有 ADR-004/007 选型实践
prerequisites:
  - ../README.md
  - ../../06-system-architecture/technical-decision/technical-decision-adr.md
  - ../../decisions/README.md
updated: 2026-12-22
---

# 中间件选型：按场景、规模、运维能力与成本决策

## 学习目标

能按业务场景、数据规模、可靠性要求、团队运维能力与成本做选型，能用「候选方案对比 + 验证」的方式落 ADR，能识别「为流行而选型」「过度组件化」等反模式。

## 前置检查

1. 选型的硬性输入有哪些？（场景/规模/一致性/可用性/团队/预算）
2. 为什么「同类组件只留一个」通常更好？什么时候允许并存？
3. 引入一个新中间件的隐性成本有哪些？（部署、监控、升级、故障处理、学习）
4. 怎么用最小实验验证选型假设？
5. 什么情况下「不加中间件」才是正确答案？

## 原理与架构

- **选型维度**：
  - 业务匹配（消息/缓存/搜索/配置/网关/限流）；
  - 规模与性能（吞吐、数据量、延迟要求——需实测而非想象）；
  - 可靠性与一致性（丢失容忍、事务/最终一致）；
  - 运维成本（部署复杂度、监控、升级、故障恢复、团队熟悉度）；
  - 生态与许可（客户端、文档、社区、商业支持、License）；
  - 可替代/可回退性（迁移成本）。
- **流程**：明确需求与约束 → 列 2～3 个候选 → 列对比维度 → 最小验证（如 ADR-006 的真实测试）→ 落 ADR → 定期复核。
- **反模式**：
  - 按「业界都在用/最新」选型；
  - 同一类能力引入多个组件（如同时 Kafka + RocketMQ）无充分理由；
  - 为小数据量引入重型中间件（ES/集群）；
  - 忽略团队不会运维的成本。
- **「不加中间件」**：用数据库/本地缓存/简单调度即可满足时，不上 MQ/ES/配置中心；复杂度是债。
- **本仓库实践**：ADR-007 选型 etcd（proposed）时明确写了「无 etcd 环境时的回退方案与非共识证明边界」；ADR-004 选 Outbox 而不用事务消息（可测试、不绑 MQ）。

```mermaid
flowchart LR
  N[需求/约束] --> C[候选 2~3 个]
  C --> D[对比: 场景/规模/运维/成本/生态]
  D --> V[最小验证]
  V --> A[ADR 记录 + 复核条件]
```

## 源码定位

概念 + 仓库 ADR；无代码。

## 最小实现

- 仓库已有选型实践：
  - [ADR-004](../../decisions/ADR-004-transaction-consistency.md)：Outbox + 幂等消费 vs 事务消息/TCC/XA，选 Outbox（真实 MySQL 验证）。
  - [ADR-006](../../decisions/ADR-006-project-tech-stack.md)：技术栈版本经真实测试确认。
  - [ADR-007](../../decisions/ADR-007-scheduler-coordination.md)：etcd vs ZooKeeper vs 数据库租约，proposed。
  - ADR-002 记录 Kafka 研究优先级（本仓库目录名 KafkaJAVA 的由来）。
- 索引：[decisions/README.md](../../decisions/README.md)。

## 业务场景

- 适用：引入 MQ/缓存/搜索/配置中心/网关/限流组件、替换现有中间件。
- 不适用：已确定且稳定的技术栈（无需重复选型）。
- 规模：组件数量与运维能力要匹配；小团队组件越少越好。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 按流行选型 | 不匹配/运维跟不上 | 按维度对比 + 验证 |
| 组件过多 | 运维/排障成本 | 同类归一、按需引入 |
| 只看功能不看运维 | 上线后难维护 | 评估运维/监控/升级成本 |
| 不做验证 | 假设错误 | 最小实验/真实测试 |
| 不写 ADR | 决策不可追溯 | 落 ADR + 复核条件 |
| 忽略 License/合规 | 法律风险 | 检查许可与合规要求 |

## 性能

性能数据应由实测得出（如 ADR-006 的真实测试、E10 Kafka 本地实验）；不在选型中编造吞吐数字。

## 方案权衡

| 方案 | 收益 | 代价 | 适用 |
|---|---|---|---|
| 按维度对比 + ADR + 验证 | 决策可追溯、可复核 | 时间成本 | 重大选型 |
| 直接跟随主流 | 快 | 可能不匹配 | 低风险选型 |
| 自建/自研 | 可控 | 长期维护成本 | 特殊需求（需充分理由） |

## 项目映射

- [交易项目](../../10-projects/project-01-trading-platform/README.md)：ADR-004/005/006 选型落地。
- [调度项目](../../10-projects/project-02-distributed-scheduler/README.md)：ADR-007（etcd，proposed）。
- [配置项目](../../10-projects/project-03-config-governance/TASK.md)：Redis 版本待选型、是否接 Nacos 待评估。

## 验收

- 资产：draft + 仓库 7 篇 ADR 选型实践。
- 个人：能对一个中间件选型写出维度对比与验证计划，并说明「不引入」的判据。

## 演进与复盘

遗留：未正式做 MQ 选型 ADR（Kafka vs RocketMQ，交易 T-P3 接真实 MQ 前需补）。
