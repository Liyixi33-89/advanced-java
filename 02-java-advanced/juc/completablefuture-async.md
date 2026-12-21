---
topic-id: completablefuture-async
stage: L-P1
status: draft
target-level: L4
evidence: theory + source-verified
env: Temurin OpenJDK 21.0.12.1 / Windows 11
prerequisites:

  - ../../01-roadmap/phase-plan.md
  - ../thread-pool/thread-pool-executor.md
updated: 2026-12-21
---

# CompletableFuture 异步编排与异常传播

## 学习目标

能设计多源并行调用并正确组合结果、处理超时和异常，能说明默认执行器（ForkJoinPool.commonPool）的风险以及如何隔离线程池。

## 前置检查

1. `supplyAsync` 不传 executor 时任务跑在哪个池？
2. `thenApply` 与 `thenCompose` 的区别？
3. 任务异常时 `get()`/`join()` 会怎样？`exceptionally`/`handle` 如何补救？
4. `allOf` 中某个任务失败，整体会怎样？如何等到全部完成？
5. `orTimeout` 和 `completeOnTimeout` 会真正取消底层任务吗？

## 原理与架构

- `CompletableFuture` 是 `CompletionStage`，内部 `result`（volatile）+ `stack`（Completion 链）表示完成状态与依赖回调。
- 默认异步执行器是 `ForkJoinPool.commonPool()`；在 Spring/Tomcat 应用中使用公共池会与全局 CPU 任务竞争，通常应传入业务线程池。
- 组合：`thenApply` 转换，`thenCompose` 扁平化依赖，`thenCombine` 合并两个结果，`allOf`/`anyOf` 聚合。
- 异常：`handle`（有异常也执行）、`exceptionally`（失败回退）、`whenComplete`（观察但传播）。
- 超时：`orTimeout` 在超时后完成 exceptionally，但不保证取消仍在跑的任务；如需取消要保留 Future 并 cancel。

## 源码定位

JDK 21 `java.util.concurrent.CompletableFuture`（`java.base/.../CompletableFuture.java`）。未在本轮贴具体行号；机制以 JDK 8+ 通用实现为准。

## 最小实现

当前无 CF 实验。计划：多源并行（模拟 3 个 200ms 下游）对比串行/并行耗时，验证超时和异常传播；不伪造结果。

## 业务场景

- 适用：商品详情聚合（基础信息+库存+价格+评价）、并行调用多个下游。
- 不适用：需要严格顺序的事务操作；下游不支持并发重试的场景。
- 规模：并行线程数受下游容量与业务线程池限制。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 默认 commonPool | 与全局争抢 | 显式传业务线程池 |
| `allOf` 不处理异常 | 吞异常或部分失败 | `handle`/`exceptionally` 统一处理 |
| `join()` 抛 CompletionException | 未捕获导致线程终止 | 外层捕获 |
| `orTimeout` 后不取消 | 下游仍占用资源 | 保存 Future cancel，或下游超时 |
| 无界并行 | 下游雪崩 | 限流/隔离池 |

## 性能

并行可降低端到端延迟（RT=max 而非 sum），但增加下游 QPS 和线程占用；未实测。默认公共池在大量阻塞任务下会降级。

## 方案权衡

| 方案 | 收益 | 代价 | 适用 |
|---|---|---|---|
| 同步串行调用 | 简单可控 | 延迟叠加 | 依赖少 |
| CompletableFuture 并行 | 降低 RT | 复杂度/资源 | 多独立下游 |
| 反应式 | 高吞吐 | 学习成本 | 全链路异步 |

## 项目映射

- [交易项目](../../10-projects/project-01-trading-platform/README.md) 商品详情可并行聚合，但下单主链路同步调用控制在必要范围。
- [调度项目](../../10-projects/project-02-distributed-scheduler/README.md) 不用于任务调度核心；Worker 并发由线程池控制。

## 验收

- 资产：本文 draft，无实验。
- 个人：能写出带业务线程池、异常和超时的并行编排，并说明默认池风险。

## 演进与复盘

遗留：补充多源并行实验与超时取消验证；未测 commonPool 争抢影响。
