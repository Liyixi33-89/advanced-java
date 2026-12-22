---
topic-id: gc-tuning-g1-zgc
stage: L-P4
status: experimentally-verified
target-level: L4
evidence: theory + experiment
env: Temurin 21.0.12.1 / Windows 11 / 16 CPU；实验 E06（128MB 堆，G1 vs ZGC 日志对比）
prerequisites:
  - ../README.md
  - ../../02-java-advanced/jvm/jfr-g1-zgc-tuning.md
updated: 2026-12-22
---

# GC 调优：G1 与 ZGC 的停顿、日志与取舍

> JVM 内部机制（Region/并发标记等）在 [02-java-advanced/jvm/jfr-g1-zgc-tuning.md](../../02-java-advanced/jvm/jfr-g1-zgc-tuning.md) 展开；本篇聚焦调优方法与实验证据。

## 学习目标

能读懂 GC 日志（Young GC / Full GC / 并发周期 / 停顿毫秒），能判断该调参数、换收集器还是查根因（分配速率/对象生命周期/堆大小），能说清 G1 与 ZGC 的取舍，不用「换 ZGC」掩盖内存泄漏或大对象问题。

## 前置检查

1. GC 日志里 `Pause Young` 和 `Pause Full` 分别意味着什么？
2. `MaxGCPauseMillis` 是硬保证吗？设太小会怎样？
3. ZGC 停顿低，为什么不是所有服务都该换？
4. Full GC 常见原因有哪些？如何区分「分配太快」与「内存泄漏」？
5. 为什么 `-Xms` 与 `-Xmx` 不相等可能带来额外停顿（堆扩容）？

## 原理与架构

- **G1**：Region 划分，Young/Old 混合回收；目标停顿通过 `MaxGCPauseMillis` 软目标控制；停顿与堆大小/对象存活率相关。
- **ZGC（JDK 21）**：并发标记/整理，停顿通常亚毫秒～毫秒级，适合大堆低延迟；代价是更高内存占用与 CPU 开销、吞吐可能略低。
- **调优顺序**：
  1. 先看是否有内存泄漏（堆直方图/堆转储，见 E05）；
  2. 确认分配速率与对象生命周期（短命对象多→Young 回收频繁但停顿短；长命对象多→Old 压力）；
  3. 调堆大小/年轻代比例（`-Xms=-Xmx` 避免扩容停顿）；
  4. 再考虑换收集器（ZGC/Shenandoah）或调 `MaxGCPauseMillis`。
- **日志**：`-Xlog:gc*` 输出到文件；看停顿时间、回收前后占用、Full GC 是否出现。
- **常见误区**：把「堆调大」当万能；忽略分配热点（JFR AllocationSample）；生产开过详细日志影响性能。
- **度量**：停顿 P99、GC 占比（`-XX:+PrintGCDetails`/JFR）、吞吐。

```mermaid
flowchart LR
  A[GC 问题] --> B{内存泄漏?}
  B -->|是| C[修代码/改持有]
  B -->|否| D[分配速率/存活率]
  D --> E[调堆/参数]
  E --> F{仍不满足}
  F -->|是| G[评估 ZGC]
  F -->|否| H[观察]
```

## 源码定位

概念 + 实验；未核对 HotSpot 源码（02 模块有机制说明）。

## 最小实现

- E06 GC 日志与停顿（Temurin 21.0.12.1，`-Xms128m -Xmx128m`，20 轮短命对象分配）：
  - stdout：`E06 rounds=20 sink=-189760 survivors=4`、`ASSERT allocationCompleted OK survivors=4`、`RESULT PASS E06`；
  - 附加观测：G1 `e06-g1.log` 53 行（如 `Pause Young ... 2.071ms`、`1.576ms`），ZGC `e06-zgc.log` 25 行，均记录对应 GC 初始化；
  - 报告见 [E06 验证](../../10-projects/project-04-performance-lab/e06-gc-analysis/verification.md)。
- 相关：E05 内存泄漏（`[B` 50487456 字节，堆转储 70MB）说明「先查泄漏再调 GC」；见 [E05 验证](../../10-projects/project-04-performance-lab/e05-memory-leak/verification.md)。

## 业务场景

- 适用：接口延迟抖动疑似 GC 停顿、Full GC 频繁、Young GC 过多、大堆服务（几十 GB）低延迟要求。
- 不适用：GC 不是瓶颈时（先查 CPU/DB/锁）；小堆学习环境不需要深度调优。
- 规模：堆越大，停顿与收集器选择越重要；ZGC 在大堆上优势更明显。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| Full GC 频繁 | 停顿长/吞吐降 | 查泄漏/大对象/晋升失败 |
| 只看停顿不看吞吐 | 换 ZGC 后吞吐下降 | 同时看吞吐/CPU/内存 |
| `Xms≠Xmx` | 堆扩容引起停顿 | 设相等（生产常见） |
| 把内存泄漏当 GC 问题 | 换收集器无效 | 先 histogram/heap dump |
| 日志开销 | 生产性能影响 | 控制日志量/低峰采样 |
| 调参无基线 | 无法判断收益 | 先压测/记录基线 |

## 性能

E06 数据：128MB 堆、20 轮短命对象分配；G1 日志 53 行（可见 `Pause Young 2.071ms`、`1.576ms`），ZGC 日志 25 行（以并发周期为主）。这是日志/模式对比，**分配压力远低于生产，不能推导 GC 吞吐优劣或停顿 SLA**；未测 Full GC。

## 方案权衡

| 方案 | 收益 | 代价 | 适用 |
|---|---|---|---|
| G1（默认） | 平衡吞吐与停顿 | 大堆停顿上升 | 大多数服务 |
| ZGC | 低停顿（大堆） | 内存/CPU 开销、吞吐可能降 | 大堆低延迟 |
| Parallel GC | 吞吐高 | 停顿长 | 批处理/离线 |
| Serial GC | 简单 | 停顿长 | 小堆/客户端 |

## 项目映射

- E06：[e06-gc-analysis](../../10-projects/project-04-performance-lab/e06-gc-analysis/README.md)
- [交易项目](../../10-projects/project-01-trading-platform/README.md)：T-P3 计划可观测性时可观察 GC/内存（未实现）。
- 机制正文：[jfr-g1-zgc-tuning](../../02-java-advanced/jvm/jfr-g1-zgc-tuning.md)

## 验收

- 机器：`powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e02-e12.ps1`（E06），报告 PASS。
- 个人：能读 GC 日志判断「先查泄漏还是调参数」，并说明 G1/ZGC 取舍。

## 演进与复盘

遗留：E06 为小堆微基准，未做生产规模/Full GC/停顿 SLA 验证；未调 `MaxGCPauseMillis` 对比实验。
