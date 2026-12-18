---
topic-id: observability-system
stage: L-P4
status: draft
target-level: L4
evidence: theory
env: "与监控栈无关的概念专题；未连接生产监控或压测环境"
prerequisites:
  - ../01-roadmap/competency-matrix.md
  - ../08-high-availability/observability/README.md
  - ../00-governance/documentation-standard.md
updated: 2026-12-18
---

# 可观测性体系

## 学习目标

把 Metrics、Logs、Traces 与 Profiling 连接成可定位问题、可验证 SLO 的体系，而不是只列三个组件名字。

## 前置检查

1. 一个 P99 突升应该看哪几类信号？怎样避免只看均值？
2. traceId 在线程池和消息消费中如何传递？哪里最容易丢？
3. SLI 与告警阈值如何绑定？什么是错误预算？
4. Profiling 的开销如何评估？什么情况下不能常开？

## 原理与架构

Metrics（聚合、告警）→ Traces（跨服务定位）→ Logs（上下文、原文）→ Profiling（代码热点）。统一用 traceId/spanId 关联，用采样控制成本；业务指标与 RED/USE 指标分开。

```mermaid
flowchart LR
    App[应用埋点] --> M[Metrics]
    App --> L[Logs]
    App --> T[Traces]
    App --> P[Profiling 按需]
    M --> A[告警/看板]
    T --> Q[跨服务定位]
    L --> Q
    P --> Q
```

## 源码定位

无具体客户端源码；本轮未联网核查 OpenTelemetry/Micrometer 版本。组件入口见 [13-resources/official-docs](../13-resources/official-docs.md)。

## 最小实现

未建立真实监控栈。线程池知识文档只要求记录实验行为断言，不冒充指标体系。后续可在实验室加入 Micrometer 指标的最小 Demo；在此之前所有生产效果均为理论。

## 业务场景

- 适用：服务数增加、跨服务延迟、需要容量/稳定性治理时。
- 不适用：单体命令行脚本不需要完整三支柱；避免过早引入重型体系。
- 规模：告警数量过多时需要分级、聚合和降噪。

## 故障与边界

| 情况 | 风险 | 对策 |
|---|---|---|
| traceId 丢失 | 无法跨服务定位 | 线程池/消息拦截器显式传播 |
| 日志过量 | 存储成本/IO | 级别、采样、保留期 |
| 指标爆炸 | Prometheus 压力 | 标签基数控制 |
| 告警风暴 | 值班疲劳 | 分级、聚合、抑制 |
| Profiling 常开 | CPU/内存开销 | 按需采样、评估开销 |

## 性能

观测自身有成本：日志 IO、指标基数、trace 采样、profiler 开销。未做测量；计划对日志/指标采样做对比实验，记录 CPU、内存和保留成本。

## 方案权衡

| 方案 | 收益 | 代价 | 风险 |
|---|---|---|---|
| Metrics + Logs + Traces + 按需 Profiling | 定位完整 | 组件多、成本高 | 需要治理基数与保留 |
| 仅日志 | 简单 | 难做聚合与链路 | 定位慢 |
| 仅指标 | 成本低 | 难还原请求上下文 | 根因不足 |

## 项目映射

- [交易项目](../10-projects/project-01-trading-platform/README.md) 的链路与 SLO 观测。
- [调度项目](../10-projects/project-02-distributed-scheduler/README.md) 的任务维度指标与故障恢复信号。
- [配置项目](../10-projects/project-03-config-governance/README.md) 的发布覆盖率与客户端版本滞后。

## 验收

- 资产：`check_repository.py` 验证本文与链接。
- 实验：Not Run；需要实际埋点 Demo、trace 丢失负样本和采样成本数据。
- 个人：能为给定故障设计“看什么信号、如何确认根因、告警怎么降噪”的方案。

## 演进与复盘

规模增长后集中式 tracing/日志成本上升，需要分级采样、冷热存储、SLO 驱动告警。遗留：监控栈选型 ADR、实验环境搭建。
