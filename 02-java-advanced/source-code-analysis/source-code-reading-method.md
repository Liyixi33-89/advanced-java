---
topic-id: source-code-reading-method
stage: L-P1
status: draft
target-level: L4
evidence: theory
env: 概念专题；仓库已有源码级正文样例（aqs-shared-lock 为 source-verified）
prerequisites:
  - ../README.md
  - ../juc/aqs-shared-lock.md
  - ../concurrency/concurrenthashmap-internals.md
updated: 2026-12-22
---

# 源码阅读方法：从调用链到设计取舍

## 学习目标

能说清源码阅读的正确顺序（从使用入口 → 调用链 → 关键数据结构 → 并发/生命周期边界 → 版本差异），避免逐行通读陷入细节；能定位「源码结论」与「版本相关」的边界，能在阅读后沉淀可验证的结论而不是复述代码。

## 前置检查

1. 拿到一个陌生类，第一步先看什么？（公开方法/使用入口 还是 全部字段实现？）
2. `HashMap` 的 `put` 调用链里，哪些分支是「正常路径」、哪些是「边界路径」？
3. 为什么读源码必须绑定版本？不同 JDK 版本实现差异会带来什么误判？
4. 并发类的源码阅读重点是什么？（状态变量、CAS、内存可见性、锁粒度）
5. 读完源码后如何验证结论不是想当然？（最小实验/断言）

## 原理与架构

- **阅读顺序**：
  1. 使用入口（API/公开方法）→ 明确要回答的问题（如「`ConcurrentHashMap` 扩容时如何保证读不加锁？」）；
  2. 调用链（方法 → 内部方法），只跟踪与问题相关的分支；
  3. 关键数据结构（数组/链表/树/队列/状态变量）；
  4. 并发/生命周期边界（何时加锁、CAS、`volatile`、GC 可达性、线程归属）；
  5. 版本差异（JDK 8 vs 17 vs 21；文档标注版本）。
- **产出物**：一份可验证结论（假设 → 源码证据 → 最小实验/断言），而不是大段代码摘抄。
- **边界**：「源码核对」只证明该版本该实现的行为，不等于规范承诺（如 `HashMap` 迭代顺序不是规范保证的）。
- **工具**：JDK 自带的 `src.zip`（Temurin 安装目录）、IDEA 跳转、`javap -c` 看字节码、JOL 看对象布局。
- **常见误区**：逐行通读、脱离版本照搬博客结论、不写实验就断言行为、忽略异常/退化分支。

```mermaid
flowchart LR
  Q[具体问题] --> E[API/使用入口]
  E --> C[调用链]
  C --> D[数据结构/状态变量]
  D --> B[并发/生命周期边界]
  B --> V[版本标注]
  V --> X[最小实验验证结论]
```

## 源码定位

本轮未逐类核对；仓库已有两篇源码级正文样例：

| 文件 | 覆盖内容 |
|---|---|
| [AQS 共享锁](../juc/aqs-shared-lock.md) | `state`、CLH 队列、`tryAcquireShared`/`tryReleaseShared` |
| [ConcurrentHashMap](../concurrency/concurrenthashmap-internals.md) | 内部结构、并发安全边界 |

## 最小实现

- 本专题为方法论；验证方式是「读源码后写一个最小程序/断言」。
- 样例：E03 锁竞争实验验证了 AtomicLong/synchronized/ReentrantLock 在 4 线程 × 100000 次下计数均 400000（见 [E03 验证](../../10-projects/project-04-performance-lab/e03-lock-contention/verification.md)）——这是把「源码理解」转成「可执行断言」的例子。

## 业务场景

- 适用：排查框架行为、判断并发语义、评估升级 JDK 的影响、性能优化前的机制确认。
- 不适用：业务代码实现细节（读自己代码不需要这套流程）。
- 规模：大型依赖（Spring/Hibernate）先定位模块与入口，不要试图通读。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 不标版本 | 结论过时/误判 | 每次标 JDK 版本 |
| 通读整个文件 | 时间浪费、抓不住重点 | 先问题再调用链 |
| 把实现当规范 | 升级后行为变化 | 区分规范保证与实现细节 |
| 只读 happy path | 漏异常/退化分支 | 特别看边界与失败分支 |
| 不做实验 | 结论想当然 | 最小断言验证 |

## 性能

源码阅读是学习活动，不产生性能数据；但结论影响性能判断（如锁粒度、扩容行为）。

## 方案权衡

| 方案 | 收益 | 代价 | 适用 |
|---|---|---|---|
| 问题驱动的调用链阅读 | 高效、结论可验证 | 需要前置问题 | 通用 |
| 逐行通读 | 全面 | 慢、易迷失 | 小类/学习初期 |
| 只看文档/博客 | 快 | 可能过时/错误 | 快速了解 |

## 项目映射

- 源码级正文：[AQS](../juc/aqs-shared-lock.md)、[ConcurrentHashMap](../concurrency/concurrenthashmap-internals.md)、[JMM](../java-memory-model/jmm-visibility.md)。
- 实验验证：[E02 JMM](../../10-projects/project-04-performance-lab/e02-jmm/README.md)、[E03 锁竞争](../../10-projects/project-04-performance-lab/e03-lock-contention/README.md)。

## 验收

- 资产：draft（方法论）+ 已有源码级正文与实验证据。
- 个人：能围绕一个具体问题读一处源码，写出「问题—源码证据—版本—实验验证」四段结论。

## 演进与复盘

遗留：未新增本轮源码核对结论；建议后续对 `ThreadPoolExecutor`/`ConcurrentHashMap` 做逐版本核对记录。
