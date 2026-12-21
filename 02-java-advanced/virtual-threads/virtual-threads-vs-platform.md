---
topic-id: virtual-threads-vs-platform
stage: L-P1
status: experimentally-verified
target-level: L4
evidence: theory + experiment
env: Temurin OpenJDK 21.0.12.1 / Windows 11；实验 E07
prerequisites:
  - ../../01-roadmap/phase-plan.md
  - ../thread-pool/thread-pool-executor.md
updated: 2026-12-21
---

# 虚拟线程与传统线程池的边界

## 学习目标

能说明虚拟线程解决的是“大量阻塞任务”的线程成本问题，不解决 CPU 密集吞吐；能判断何时用虚拟线程、何时用平台线程池。

## 前置检查

1. 虚拟线程是什么调度在什么上的？载体线程是什么？
2. 1000 个 sleep 任务用虚拟线程和 100 个平台线程的耗时差异来自哪里？
3. CPU 密集型任务用虚拟线程会更快吗？
4. 虚拟线程会绕过线程池限制吗？需要限流吗？

## 原理与架构

- 平台线程：1:1 映射 OS 线程，创建成本高，数量受内存/调度限制。
- 虚拟线程（JEP 444，JDK 21）：由 JVM 调度到少量载体线程（ForkJoinPool），阻塞时卸载栈，适合大量 IO 等待。
- 虚拟线程不是“无限并发”：下游数据库连接、连接池、文件句柄、CPU 仍是瓶颈；并发仍需信号量/限流。
- 线程局部变量、ThreadLocal 在大量虚拟线程下可能放大内存，需注意。

## 源码定位

JDK 21 `java.lang.VirtualThread`（`java.base/java/lang/VirtualThread.java` 内部实现），`Executors.newVirtualThreadPerTaskExecutor()` 是标准入口。未在本实验核对内部调度源码行号。

## 最小实现

E07 实验：[e07-virtual-threads](../../10-projects/project-04-performance-lab/e07-virtual-threads/README.md)（`lab.virtualthread.VirtualThreadLab`）。
1000 个 sleep 200ms 任务：虚拟线程约 250ms，100 平台线程约 2s。实际输出见 [verification](../../10-projects/project-04-performance-lab/e07-virtual-threads/verification.md)。

## 业务场景

- 适用：大量并发外部 IO（HTTP 调用、定时任务、消息消费等待）。
- 不适用：CPU 密集型计算、需要严格线程池限制的老框架内部（需 pinning 评估）、对 ThreadLocal 敏感的场景。
- 规模：并发数受下游资源约束，不是虚拟线程数。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 虚拟线程数量无上限 | 下游被打爆 | Semaphore/限流/连接池 |
| 在同步块内阻塞 | 可能 pin 载体线程（JDK 21 需注意） | 升级 JDK 或审视同步块 |
| 依赖 ThreadLocal 缓存 | 内存放大 | 避免大对象 ThreadLocal |
| CPU 密集任务 | 不会加速 | 平台线程池/并行流 |

## 性能

实验只测阻塞 sleep 场景，不是吞吐压测；CPU 密集对比未测。虚拟线程创建/调度有额外开销，在高频短任务上未必更优。

## 方案权衡

| 方案 | 收益 | 代价 | 适用 |
|---|---|---|---|
| 虚拟线程 | 大量阻塞任务低线程成本 | 下游限流/兼容性风险 | IO 密集 |
| 平台线程池 | 可控、成熟 | 线程成本高 | CPU 密集/老框架 |
| 反应式 | 高吞吐 | 编程复杂度 | 框架支持 |

## 项目映射

- [交易项目](../../10-projects/project-01-trading-platform/README.md) 的 HTTP 下游调用层可评估虚拟线程；数据库连接池仍是瓶颈。
- [调度项目](../../10-projects/project-02-distributed-scheduler/README.md) Worker 执行长任务可评估虚拟线程，但任务并发需配额。

## 验收

- 资产：E07 已 PASS，见 verification.md。
- 个人：能解释 sleep 场景差异来自调度而非“虚拟线程更快”，并说明限流边界。

## 演进与复盘

遗留：未测 CPU 密集、pinning、ThreadLocal 内存对比；JDK 21 的 synchronized pinning 需单独实验。
