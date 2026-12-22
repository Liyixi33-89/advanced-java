# 高可用与稳定性

> 状态：**正文已建**（9 个专题入口均有 draft 正文）；个人学习与能力验收仍待完成。

## 定位

从“会用限流熔断”升级为“设计多层容灾与故障恢复体系”。覆盖隔离、降级、容灾、混沌工程、可观测性与 SLO/错误预算。与 [05-middleware-architecture](../05-middleware-architecture/README.md) 的边界：Sentinel 等组件机制在 05，治理策略与指标体系在 08。

## 前置

- [阶段计划](../01-roadmap/phase-plan.md) L-P4
- [统一词汇](../00-governance/glossary.md)：SLI/SLO/SLA、错误预算、P99
- [故障分析提示词](../.ai/prompts/failure-analysis.md)

## 学习顺序

1. high-availability-design：故障域与冗余
2. fault-isolation / rate-limiting / circuit-breaking / graceful-degradation
3. observability：指标、日志、链路
4. slo-sla-error-budget：可度量目标
5. disaster-recovery：RPO/RTO 与多活
6. chaos-engineering：受控故障演练

## 主题索引

| 主题 | 状态 |
|---|---|
| [high-availability-design](high-availability-design/high-availability-design-redundancy.md) / [fault-isolation](fault-isolation/fault-isolation-bulkhead.md) | draft |
| [rate-limiting](rate-limiting/circuit-breaker-degrade.md) / [circuit-breaking](circuit-breaking/circuit-breaking-state-machine.md) / [graceful-degradation](graceful-degradation/graceful-degradation-design.md) | draft |
| [observability](observability/observability-metrics-logs-traces.md) / [slo-sla-error-budget](slo-sla-error-budget/slo-sla-error-budget-basics.md) | draft |
| [disaster-recovery](disaster-recovery/disaster-recovery-rpo-rto.md) / [chaos-engineering](chaos-engineering/chaos-engineering-practice.md) | draft |

## 本模块 Gate

引用 [质量 Gate](../00-governance/quality-gates.md)。特有验收：给出检测信号、恢复动作、RPO/RTO 依据；不得把短实验写成 99.95% 可用性证明，不得编造故障经历。

## 关联项目

- 三大项目（[交易](../10-projects/project-01-trading-platform/README.md)、[调度](../10-projects/project-02-distributed-scheduler/README.md)、[配置](../10-projects/project-03-config-governance/README.md)）提供真实演练证据。

## 目录入口（仅索引）

- [high-availability-design](high-availability-design/README.md)
- [fault-isolation](fault-isolation/README.md)
- [rate-limiting](rate-limiting/README.md)
- [circuit-breaking](circuit-breaking/README.md)
- [graceful-degradation](graceful-degradation/README.md)
- [disaster-recovery](disaster-recovery/README.md)
- [chaos-engineering](chaos-engineering/README.md)
- [observability](observability/README.md)
- [slo-sla-error-budget](slo-sla-error-budget/README.md)
