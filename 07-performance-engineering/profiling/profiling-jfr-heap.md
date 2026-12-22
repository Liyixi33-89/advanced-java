---
topic-id: profiling-jfr-heap
stage: L-P4
status: experimentally-verified
target-level: L4
evidence: theory + experiment
env: Temurin 21.0.12.1 / Windows 11 / 16 CPU；实验 E04、E05；未装 async-profiler，未做 MAT 支配树
prerequisites:
  - ../README.md
  - ../../02-java-advanced/jvm/jfr-g1-zgc-tuning.md
updated: 2026-12-22
---

# 性能剖析：JFR 采样、堆直方图与内存泄漏定位

## 学习目标

能用 JFR 采样定位 CPU 热点方法，能用 `jcmd` 堆直方图/堆转储判断内存占用来源，能区分「CPU 高」「内存涨」「GC 频繁」三类问题的排查路径。

## 前置检查

1. JFR 的 `jdk.ExecutionSample` 能回答什么问题？
2. 火焰图横轴/纵轴各代表什么？
3. `GC.class_histogram` 看什么？实例数还是字节数？
4. 堆转储（heap dump）文件很大，如何快速分析？
5. 内存泄漏与内存「不够用」的区别？

## 原理与架构

- **CPU 剖析**：JFR 按周期采样调用栈（如 `jdk.ExecutionSample`），聚合后热点方法占比高即为瓶颈；生产可用 `jcmd JFR.start/dump`，低开销。
- **火焰图**：纵轴调用深度、横轴采样占比，宽条即热点；需要 async-profiler/perf 等。
- **内存剖析**：`jcmd GC.class_histogram` 看类实例数与字节数（保留的 `[B` 大即 byte[]）；`GC.heap_dump` 生成 hprof 用 MAT/VisualVM 分析强引用链。
- **泄漏判定**：对象生命周期结束仍被静态集合/长生命周期对象引用；表现是老年代持续增长、Full GC 后不下降。
- **GC 问题**：GC 日志看 pause、频率、晋升；JFR GC 事件看分配速率。

```mermaid
flowchart LR
  A[症状] --> B{CPU 高?}
  B -->|是| C[JFR ExecutionSample/火焰图]
  B -->|否| D{内存涨?}
  D -->|是| E[jcmd histogram/heap dump]
  D -->|否| F[GC 日志/停顿]
```

## 源码定位

概念 + 实验；未核对 JFR 内部源码。

## 最小实现

- E04 CPU 热点：JFR 记录 472 次 `ExecutionSample`，热点样本落在 `CpuHotspotLab.main` 第 19 行循环。见 [E04 验证](../../10-projects/project-04-performance-lab/e04-cpu-hotspot/verification.md)。
- E05 内存泄漏：静态 `List<byte[]>` 持有 64×1MB；`GC.class_histogram` 中 `[B` 字节数 50487456；堆转储文件 70296879 字节。见 [E05 验证](../../10-projects/project-04-performance-lab/e05-memory-leak/verification.md)。

## 业务场景

- 适用：接口延迟升高、CPU 打满、内存持续上涨、Full GC 频繁。
- 不适用：无复现条件的偶发问题（需先补监控/日志）。
- 规模：生产要控制采样开销（JFR 低开销；heap dump 会 STW 需评估）。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 采样率过低 | 热点样本不足 | 提高采样/延长采集 |
| heap dump 太大 | STW/磁盘打满 | 低峰期采集/先 histogram |
| JIT 内联 | 方法被内联，栈上不显示 | 看调用者/禁用内联对照 |
| 只看 GC | 误判为内存不足 | histogram 查持有链 |
| 泄漏与容量混淆 | 盲目扩堆 | 先确认对象是否应存活 |

## 性能

E04/E05 是单机机制实验（16 CPU 本机），证明采集与定位路径可行，不构成生产性能结论。E04 记录 472 个采样样本；E05 堆转储约 70MB。

## 方案权衡

| 工具 | 收益 | 代价 | 适用 |
|---|---|---|---|
| JFR（JDK 自带） | 低开销、事件全 | 需解析/工具 | 生产常用 |
| async-profiler | 火焰图直观、低开销 | 需安装 | 精细 CPU/分配剖析 |
| jcmd histogram | 快速看类占用 | 不含引用链 | 内存初筛 |
| heap dump + MAT | 定位引用链 | 大文件/需 STW | 泄漏定位 |

## 项目映射

- E04：[e04-cpu-hotspot](../../10-projects/project-04-performance-lab/e04-cpu-hotspot/README.md)
- E05：[e05-memory-leak](../../10-projects/project-04-performance-lab/e05-memory-leak/README.md)
- [交易项目](../../10-projects/project-01-trading-platform/README.md) T-P3 计划补可观测性与排障演练。

## 验收

- 机器：`powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e02-e12.ps1`（E04/E05），报告 PASS。
- 个人：能对一个 CPU/内存问题选择合适工具并说明判定依据。

## 演进与复盘

遗留：未安装 async-profiler 生成火焰图；E05 未用 MAT 做支配树与引用链分析。
