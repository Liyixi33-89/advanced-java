---
topic-id: jfr-g1-zgc-tuning
stage: L-P1
status: draft
target-level: L4
evidence: theory + experiment
env: Temurin OpenJDK 21.0.12.1；实验 E04/E05/E06
prerequisites:
  - ../../01-roadmap/phase-plan.md
  - README.md
updated: 2026-12-22
---

# JVM 调优：JFR、G1 与 ZGC 的适用边界

## 学习目标

能用 JFR 定位 CPU/分配热点，能解释 G1 与 ZGC 的取舍，能读懂 GC 日志里的停顿与并发周期，能避免用“调大堆/换 ZGC”掩盖根因。

## 前置检查

1. G1 的 `MaxGCPauseMillis` 是硬保证吗？
2. ZGC 停顿很低，为什么大多数业务仍用 G1？
3. Full GC 常见原因有哪些？各自如何排查？
4. JFR 的 `jdk.ExecutionSample` 和 `jdk.ObjectAllocationSample` 分别用来找什么？
5. 为什么 `-Xms` 与 `-Xmx` 不相等可能造成额外停顿？

## 原理与架构

- **G1**：堆分 Region，Young/Old 混合回收；`MaxGCPauseMillis` 是目标而非硬约束，设太小会增加回收次数/降低吞吐。
- **ZGC（JDK 21 分代/并发）**：并发标记/整理，停顿通常在毫秒级以下，但吞吐/内存占用/CPU 份额有代价，适合大堆低延迟场景。
- **JFR**：低开销采样，事件如 `jdk.ExecutionSample`（CPU 栈）、`jdk.ObjectAllocationSample`（分配热点）、GC 事件；可在生产短期开启，分析后关闭。
- **常见定位**：CPU 高→JFR/async-profiler 火焰图；内存持续涨→`jcmd GC.class_histogram`/heap dump；GC 频繁→GC 日志看回收前后占用与停顿。

```mermaid
flowchart LR
  A[现象: CPU/延迟/GC] --> B[JFR 采样]
  B --> C{热点类型}
  C -->|CPU| D[ExecutionSample 栈]
  C -->|分配| E[AllocationSample + GC 日志]
  D --> F[优化代码/锁/缓存]
  E --> G[减小对象/调堆/换GC]
```

## 源码定位

本轮未逐行核对 HotSpot 源码；依据 JFR 实验与官方文档方法论（见 [official-docs](../../13-resources/official-docs.md)，未联网逐条核对）。

## 最小实现

相关实验（真实运行）：

- [E04 CPU 热点](../../10-projects/project-04-performance-lab/e04-cpu-hotspot/README.md)：JFR `jdk.ExecutionSample` 472 条样本命中 `CpuHotspotLab.main` 热点行（见 [verification](../../10-projects/project-04-performance-lab/e04-cpu-hotspot/verification.md)）。
- [E05 内存泄漏](../../10-projects/project-04-performance-lab/e05-memory-leak/README.md)：`jcmd GC.class_histogram` 显示 `[B` 2729 个/50.5MB；`GC.heap_dump` 70MB hprof（见 [verification](../../10-projects/project-04-performance-lab/e05-memory-leak/verification.md)）。
- [E06 GC 对比](../../10-projects/project-04-performance-lab/e06-gc-analysis/README.md)：128MB 堆 20 轮短命分配，G1 53 行 GC 日志、ZGC 25 行（见 [verification](../../10-projects/project-04-performance-lab/e06-gc-analysis/verification.md)）。

## 业务场景

- 适用：CPU 高/内存涨/GC 停顿导致延迟抖动的排查与调参评估。
- 不适用：没有证据就盲目换 ZGC 或无限加堆。
- 规模：大堆低延迟 vs 吞吐优先；需结合业务 SLA。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 只把 `MaxGCPauseMillis` 调小 | GC 更频繁 | 先看分配率/对象生命周期 |
| 大量短命大对象 | 分配压力/晋升 | 减少分配、对象复用 |
| 内存泄漏误以为堆太小 | 加堆掩盖问题 | histogram/heap dump 找根引用 |
| JFR 长时间全开 | 磁盘/开销 | 短期采样、按需开启 |
| ZGC 在小堆高吞吐场景 | 吞吐未必更优 | 以实验对比（见 E06 局限） |

## 性能

E06 只对比日志/模式，未测吞吐/停顿 SLA；不能据此说 ZGC 更快。生产调优需带硬件/负载/GC 日志/指标。

## 方案权衡

| 方案 | 收益 | 代价 | 适用 |
|---|---|---|---|
| 调 G1 参数 | 控制停顿目标 | 需压测验证 | 主流默认 |
| ZGC | 极低停顿 | 吞吐/内存/CPU 成本 | 大堆低延迟 |
| 减少对象分配/泄漏修复 | 根治 | 改代码成本 | 所有场景优先 |

## 项目映射

- [交易项目](../../10-projects/project-01-trading-platform/README.md) T-P3 压测时记录 GC 日志与停顿，不用调参掩盖业务问题。
- E04/E05/E06 为实验载体。

## 验收

- 资产：E04/E05/E06 已 PASS（单机机制）。
- 个人：能独立用 JFR + histogram 定位一次问题并解释 G1/ZGC 取舍。

## 演进与复盘

遗留：未装 async-profiler、未做 MAT 图形化支配树、未测 ZGC 吞吐对比；需补压测数据后更新。
