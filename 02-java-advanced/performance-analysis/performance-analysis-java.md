---
topic-id: performance-analysis-java
stage: L-P2
status: draft
target-level: L4
evidence: theory + experiment
env: Temurin 21.0.12.1 / Windows 11 / 16 CPU；实验 E03/E04/E05/E06/E07
prerequisites:
  - ../README.md
  - ../jvm/jfr-g1-zgc-tuning.md
  - ../../07-performance-engineering/profiling/profiling-jfr-heap.md
updated: 2026-12-22
---

# Java 性能分析：CPU、内存、GC 与锁的证据链

> 机制（JFR/G1/ZGC、线程池、JMM）在 02 展开；容量评估与压测方法在 [07-performance-engineering](../../07-performance-engineering/README.md)。本篇是 02 侧的「怎么查」入口，不重复 07 的方法论。

## 学习目标

能针对 CPU 高、内存涨、GC 抖动、锁竞争四类现象选对分析工具（JFR、`jcmd`、GC 日志、jstack），能给出可复现的证据而不是猜测，并能区分「机制问题（02）」与「容量/压测问题（07）」。

## 前置检查

1. CPU 高先看 JFR 还是先看 GC 日志？判断依据是什么？
2. `jcmd GC.class_histogram` 与 heap dump 分别适合什么场景？
3. GC 日志能看出什么？看不出什么？
4. 锁竞争如何观察？（jstack / JFR 锁事件 / 吞吐随并发变化）
5. 什么时候需要 async-profiler 而不是 JFR？

## 原理与架构

- **四类现象 → 工具**：
  - CPU 高：JFR `jdk.ExecutionSample` 采样热点栈（E04：472 次样本落在 `CpuHotspotLab.main` 第 19 行）；
  - 内存涨：`jcmd GC.class_histogram` 看类占用（E05：`[B` 50487456 字节）、`GC.heap_dump` 生成 hprof（E05：70296879 字节）查引用链；
  - GC 抖动：`-Xlog:gc*` 看 Young/Full 停顿（E06：G1 日志 53 行含 `Pause Young 2.071ms`、`1.576ms`；ZGC 25 行）；
  - 锁竞争：E03 用 AtomicLong/synchronized/ReentrantLock 各 4 线程×100000 次计数均 400000，说明正确性验证；竞争分析需 jstack/JFR。
- **线程模型**：虚拟线程（E07）与传统线程池的取舍见 [虚拟线程](../virtual-threads/virtual-threads-vs-platform.md)。
- **边界**：这些实验都是本机微基准（16 CPU、Windows 11、JDK 21），不能推导生产容量。

```mermaid
flowchart LR
  P[现象] --> Q{哪一类}
  Q -->|CPU 高| A[JFR ExecutionSample]
  Q -->|内存涨| B[jcmd histogram/heap dump]
  Q -->|GC 抖动| C[-Xlog:gc*]
  Q -->|锁竞争| D[jstack/JFR]
  A --> E[证据+复测]
```

## 源码定位

本轮未核对 JDK 源码；机制解释见 [JVM 调优](../jvm/jfr-g1-zgc-tuning.md) 与 [源码阅读方法](../source-code-analysis/source-code-reading-method.md)。

## 最小实现

- 实验入口：`tools/verify-e02-e12.ps1`；报告分别在 `10-projects/project-04-performance-lab/e03-lock-contention`、`e04-cpu-hotspot`、`e05-memory-leak`、`e06-gc-analysis`、`e07-virtual-threads` 的 `verification.md`。
- 交易项目 T-P1/T-P2：真实 MySQL 19 项测试，未做 JVM 性能分析（T-P3 计划）。

## 业务场景

- 适用：接口延迟抖动、Full GC 频发、CPU 持续打高、内存随请求增长不回落。
- 不适用：问题在 DB/网络/下游时（应先看 EXPLAIN/链路，而不是 JVM）。
- 规模：单机实验验证方法；生产需低开销采样与长期观察。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 把 GC 问题当调参 | 内存泄漏被掩盖 | 先 histogram/heap dump |
| 只看平均值 | 尾部被掩盖 | 看 P99 与 GC 停顿分布 |
| 采样过短 | 热点样本不足 | 延长采样/多轮 |
| 堆转储过频 | STW/磁盘压力 | 低峰采集，先 histogram |
| 只看 JVM | 忽略 DB/下游瓶颈 | 结合 EXPLAIN/链路 |
| 误把微基准当容量 | 误导容量规划 | 标注局限 |

## 性能

实验数据（本机微基准）：E04 JFR 472 次样本；E05 `[B` 50487456 字节、堆转储 70296879 字节；E06 G1 日志 53 行 / ZGC 25 行（128MB 堆、20 轮）。不代表生产能力。

## 方案权衡

| 方案 | 收益 | 代价 | 适用 |
|---|---|---|---|
| JFR（JDK 自带） | 低开销、事件全 | 需工具解析 | 生产常用 |
| async-profiler | 火焰图直观 | 需安装 | 精细剖析 |
| jcmd 直方图 | 快速看占用 | 无引用链 | 内存初筛 |
| GC 日志 | 直接看停顿 | 信息维度有限 | GC 问题 |

## 项目映射

- [性能实验室](../../10-projects/project-04-performance-lab/thread-pool/README.md)：E03～E07 载体。
- [交易项目](../../10-projects/project-01-trading-platform/README.md)：T-P3 计划补可观测性与排障（未实现）。
- 压测方法见 [07 load-testing](../../07-performance-engineering/load-testing/load-testing-methodology.md)。

## 验收

- 机器：`powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e02-e12.ps1`，报告 PASS。
- 个人：能对四类现象各选一个工具并解释依据与局限。

## 演进与复盘

遗留：未安装 async-profiler；E05 未做 MAT 支配树；未在真实服务上做过 JVM 排障。
