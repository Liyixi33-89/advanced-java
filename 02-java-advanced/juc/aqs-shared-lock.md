---
topic-id: aqs-shared-lock
stage: L-P1
status: draft
target-level: L4
evidence: source-verified + theory
env: Temurin OpenJDK 21.0.12.1 / Windows 11
prerequisites:

  - ../../01-roadmap/phase-plan.md
  - ../java-memory-model/jmm-visibility.md
updated: 2026-12-21
---

# AQS：共享锁与独占锁的机制边界

## 学习目标

能解释 AQS 的 `state`、CLH 队列、`tryAcquire/tryRelease` 与 `tryAcquireShared/tryReleaseShared` 的差异，能说明 `ReentrantLock` 公平/非公平锁与 `Semaphore`/`CountDownLatch` 的共享语义。

## 前置检查

1. AQS 的 `state` 在独占锁和共享锁中分别代表什么？
2. `ReentrantLock` 公平锁如何判断“前面有人排队”？
3. 为什么 `acquireShared` 成功后需要传播唤醒？
4. `synchronized` 与 `ReentrantLock` 在可中断、超时、公平性上有什么差别？
5. 自旋等待在单核/高竞争下会有什么风险？

## 原理与架构

JDK 21 `AbstractQueuedSynchronizer`（`java.base/java/util/concurrent/locks/AbstractQueuedSynchronizer.java`，已定位到 `acquire(int)` 在 1022 行）：

- `state` 是 `volatile int`，独占锁表示持有线程重入计数，共享锁表示许可数量；
- 获取失败入 CLH 变体队列（`Node`，含 prev/next/status/SHARED 标记），通过 `LockSupport.park` 阻塞；
- 独占：`tryAcquire` 成功则 setExclusiveOwnerThread；释放时唤醒后继；
- 共享：`tryAcquireShared` 返回值 <0 失败，>=0 成功，释放后通过 `doReleaseShared`/`setHeadAndPropagate` 传播唤醒，允许多线程同时通过（如 `Semaphore`、`CountDownLatch`）；
- 公平锁通过 `hasQueuedPredecessors()` 判断队列前驱，非公平锁直接 CAS 抢。

```mermaid
flowchart TD
  A[acquire/shared] --> B{tryAcquire 成功?}
  B -->|是| C[持有/返回]
  B -->|否| D[入队 Node]
  D --> E[park 等待前驱唤醒]
  E --> F[被唤醒后重试]
```

## 源码定位

| 版本 | 类/方法 | 状态 |
|---|---|---|
| JDK 21.0.12.1 | `AbstractQueuedSynchronizer.acquire(int)`（`java.base/.../AbstractQueuedSynchronizer.java:1022`） | 已定位入口；未逐行讲解所有私有方法 |
| JDK 21.0.12.1 | `ReentrantLock$FairSync.tryAcquire` / `NonfairSync` | 理论依据，未在本文贴源码 |

> 未在此次实验验证 AQS 内部行为，不声称已做 AQS 实验；需要以源码阅读与单测闭环后再升 experimentally-verified。

## 最小实现

当前无 AQS 实验代码。计划：手写简化 AQS（state + 队列 + park/unpark）与 `ReentrantLock`/`Semaphore` 对比；不把 `synchronized` 当作 AQS 实现（两者不同）。

## 业务场景

- 适用：需要可中断、超时、公平锁、条件队列的锁；共享资源许可控制。
- 不适用：普通互斥且无高级功能可直接 `synchronized`（JVM 优化更好）。
- 规模：高竞争下排队与上下文切换成本；锁粒度应尽量小。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 忘记 unlock | 死锁 | try/finally |
| 公平锁吞吐低 | 竞争成本高 | 默认非公平；评估公平性需求 |
| 共享锁释放不传播 | 等待线程永久阻塞 | 依赖 AQS 正确实现；自研需测试 |
| 持有锁调用外部 RPC | 长时间阻塞 | 缩小锁范围，避免 IO |

## 性能

无实验数据，未写吞吐结论。已知：公平锁比非公平锁吞吐低（排队切换），但这是通用机制认识，非本仓库实测。

## 方案权衡

| 方案 | 收益 | 代价 | 适用 |
|---|---|---|---|
| `synchronized` | JVM 优化、简单 | 不可中断/超时/公平 | 简单互斥 |
| `ReentrantLock` | 可中断、超时、公平 | 需手工 unlock | 复杂锁 |
| `StampedLock` | 乐观读、读写分离 | 不可重入 | 读多写少 |

## 项目映射

- [交易项目](../../10-projects/project-01-trading-platform/README.md) 库存扣减优先数据库条件更新，不使用本地 AQS 锁保证跨进程一致性。
- [调度项目](../../10-projects/project-02-distributed-scheduler/README.md) 本地分片状态可用 JUC 锁，但分布式锁/租约另在 04 模块。

## 验收

- 资产：本文 draft，源码入口已定位，无实验。
- 个人：能画出独占/共享获取与释放流程，解释公平锁判断；完成自研 AQS 实验后升 L4。

## 演进与复盘

遗留：需补充 AQS 自研实验与 JDK 源码调用链逐行讲解；未验证 `StampedLock` 饥饿风险实验。
