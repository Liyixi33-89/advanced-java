# 性能工程

> 状态：**待学习**。线程池实验已作为试点运行，见 [性能实验室](../10-projects/project-04-performance-lab/thread-pool/README.md)。

## 定位

从“优化单个接口”升级为“系统级容量规划与性能治理”。与 [02-java-advanced](../02-java-advanced/README.md) 的边界：JVM/并发机制在 02，**压测方法、容量评估、瓶颈定位流程在 07**。同一机制只在一处展开。

## 前置

- [阶段计划](../01-roadmap/phase-plan.md) L-P1 / L-P4
- [02-java-advanced](../02-java-advanced/README.md) 的机制基础
- [实验报告模板](../.ai/templates/experiment-report.md)

## 学习顺序

1. performance-methodology：指标与测试方法
2. profiling：JFR / async-profiler / 火焰图
3. load-testing：负载模型与端到端 P99
4. capacity-planning：容量目标与瓶颈
5. gc-tuning / sql-optimization / cache-optimization
6. bottleneck-analysis：CPU、内存、锁、IO

## 主题索引

| 主题 | 状态 |
|---|---|
| [performance-methodology](performance-methodology/performance-methodology-metrics.md) / [profiling](profiling/profiling-jfr-heap.md) | draft/experimental |
| [load-testing](load-testing/load-testing-methodology.md) / [capacity-planning](capacity-planning/capacity-planning-basics.md) | experimental/draft（E12 微基准） |
| [gc-tuning](gc-tuning/gc-tuning-g1-zgc.md)（E06）/ [sql-optimization](sql-optimization/sql-optimization-explain.md)（E08）/ [cache-optimization](cache-optimization/cache-optimization-design.md) | draft/experimental |
| [bottleneck-analysis](bottleneck-analysis/bottleneck-analysis-guide.md) | draft |

## 本模块 Gate

引用 [质量 Gate](../00-governance/quality-gates.md)。特有验收：压测报告含硬件、负载分布、成功吞吐/拒绝率、端到端 P99、持续时间与原始数据；**短实验不得冒充容量结论**。

## 关联项目

- [性能实验室](../10-projects/project-04-performance-lab/thread-pool/README.md)：线程池实验载体。
- 容量与压测结果回馈三大项目，不在本项目重复造机制。

## 目录入口（仅索引）

- [performance-methodology](performance-methodology/README.md)
- [profiling](profiling/README.md)
- [load-testing](load-testing/README.md)
- [capacity-planning](capacity-planning/README.md)
- [gc-tuning](gc-tuning/README.md)
- [sql-optimization](sql-optimization/README.md)
- [cache-optimization](cache-optimization/README.md)
- [bottleneck-analysis](bottleneck-analysis/README.md)
