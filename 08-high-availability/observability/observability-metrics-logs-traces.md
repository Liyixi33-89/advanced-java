---
topic-id: observability-metrics-logs-traces
stage: L-P4
status: draft
target-level: L5
evidence: theory
env: 概念专题；未引入指标/链路组件
prerequisites:
  - ../../01-roadmap/phase-plan.md
  - README.md
  - ../slo-sla-error-budget/README.md
updated: 2026-12-22
---

# 可观测性：指标、日志与链路

## 学习目标

能区分 metrics/logging/tracing 各自回答的问题，能设计黄金信号与告警、能解释高基数与采样的取舍，能定位「看得到但查不出」的排障短板。

## 前置检查

1. 指标、日志、链路分别适合回答什么问题？
2. 什么是 RED / USE / 四大黄金信号？
3. 为什么高基数标签会让监控系统成本爆炸？
4. 链路采样率如何影响问题定位？
5. 告警应该基于什么阈值/症状？

## 原理与架构

- **Metrics**：聚合数值，适合趋势、告警、容量；标签（label）维度高会爆炸（卡片数 = 组合数）。

- **Logging**：详细事件，适合排障与审计；需结构化（JSON）与 traceId 关联，成本高需分层/采样。

- **Tracing**：请求跨服务调用链，定位耗时与错误点；依赖上下文传播（traceId/spanId）。

- **黄金信号**：延迟、流量、错误、饱和度；RED（Rate/Errors/Duration）面向服务，USE（Utilization/Saturation/Errors）面向资源。

- **告警**：优先基于 SLO 消耗（burn rate）与症状（用户可见），避免噪音；告警须可执行。

- **成本**：指标高基数、日志量大、全量链路都昂贵；需采样、降级、保留策略。

```mermaid
flowchart LR
  S[Service] --> M[Metrics 聚合]
  S --> L[Logs 结构化]
  S --> T[Traces 调用链]
  M --> A[告警/SLO]
  L --> D[排障/审计]
  T --> D
```

## 源码定位

概念专题；未引入 Micrometer/OpenTelemetry 等组件，未核对源码。

## 最小实现

- 交易项目 T-P1 有 `TraceIdFilter` 与请求 `traceId`（代码级最小实现），但未接入指标/链路系统。

- 无集中日志与链路存储；无告警。

## 业务场景

- 适用：多实例、多依赖服务的排障与容量管理。

- 不适用：单机小脚本不需要完整可观测体系。

- 规模：实例数/指标基数/日志量决定成本；需先建关键 SLI。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 指标标签高基数 | 监控成本爆炸 | 限制维度/聚合 |
| 日志无 traceId | 跨服务难关联 | 结构化 + 上下文传播 |
| 全量链路采样 | 存储成本高 | 采样 + 慢请求全采 |
| 告警阈值静态 | 误报/漏报 | SLO burn rate/基线 |
| 监控自身故障 | 盲区 | 独立监控与心跳 |

## 性能

可观测性自身有开销（埋点/日志/采样）；需评估对延迟与吞吐影响。未实测。

## 方案权衡

| 方案 | 收益 | 代价 | 适用 |
|---|---|---|---|
| 仅日志 | 简单 | 聚合难、成本高 | 小系统 |
| 指标+日志+trace（OpenTelemetry） | 完整 | 接入与存储成本 | 中大型 |
| 只指标+告警 | 成本低 | 排障难 | 简单服务 |

## 项目映射

- [交易项目](../../10-projects/project-01-trading-platform/README.md)：T-P1 有 traceId；T-P3 计划补指标。

- [配置项目](../../10-projects/project-03-config-governance/README.md) C-P3 计划可观测性（未实现）。

## 验收

- 资产：draft（理论）。

- 个人：能为一个服务设计 SLI/告警与排障路径，并解释高基数与采样代价。

## 演进与复盘

遗留：未接入指标/链路组件，未做压测下的观测开销评估。
