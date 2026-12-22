# 系统架构与设计能力

> 状态：**正文已建**（9 个专题入口均有 draft 正文）；个人学习与能力验收仍待完成。

## 定位

从“完成模块设计”升级为“完成复杂系统架构与技术选型”。覆盖领域建模、边界划分、架构模式与演进。与 [04-distributed-system](../04-distributed-system/README.md) 的边界：分布式机制在 04，何时用、如何切分、如何演进在 06。

## 前置

- [六域能力矩阵](../01-roadmap/competency-matrix.md)
- [阶段计划](../01-roadmap/phase-plan.md) L-P4
- [ADR 模板](../.ai/templates/adr.md)与[架构评审提示词](../.ai/prompts/architecture-review.md)

## 学习顺序

1. architecture-fundamentals：质量属性与约束
2. ddd / domain-modeling：限界上下文、聚合、领域事件
3. modular-monolith / microservices：拆分代价与边界
4. event-driven / cqrs：读写模型与最终一致性
5. architecture-evolution：演进与回退
6. technical-decision：成本、收益、风险与决策留痕

## 主题索引

| 主题 | 状态 |
|---|---|
| [architecture-fundamentals](architecture-fundamentals/architecture-fundamentals-quality-attrs.md) / [ddd](ddd/ddd-bounded-context-aggregate.md) / [domain-modeling](domain-modeling/domain-modeling-core.md) | draft |
| [modular-monolith](modular-monolith/modular-monolith-boundaries.md) / [microservices](microservices/microservices-split-tradeoffs.md) | draft |
| [event-driven](event-driven/event-driven-architecture.md) / [cqrs](cqrs/cqrs-read-write-model.md) | draft |
| [architecture-evolution](architecture-evolution/architecture-evolution-path.md) / [technical-decision](technical-decision/technical-decision-adr.md) | draft |

## 本模块 Gate

引用 [质量 Gate](../00-governance/quality-gates.md)。特有验收：每个方案有上下文、备选方案、后果与回退；能说明为什么拆/不拆，以及规模增长后哪里先坏。目标 L4～L5。

## 关联项目

- [交易项目](../10-projects/project-01-trading-platform/README.md)：DDD 与 ADR 的唯一实现载体。
- [架构案例库](../11-architecture-cases/README.md)收录带证据的分析，不复制本项目正文。

## 目录入口（仅索引）

- [architecture-fundamentals](architecture-fundamentals/README.md)
- [ddd](ddd/README.md)
- [modular-monolith](modular-monolith/README.md)
- [microservices](microservices/README.md)
- [event-driven](event-driven/README.md)
- [cqrs](cqrs/README.md)
- [domain-modeling](domain-modeling/README.md)
- [architecture-evolution](architecture-evolution/README.md)
- [technical-decision](technical-decision/README.md)
