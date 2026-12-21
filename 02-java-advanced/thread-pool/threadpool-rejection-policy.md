---
topic-id: threadpool-rejection-policy
stage: L-P1
status: draft
target-level: L4
evidence: source-verified + theory
env: Temurin OpenJDK 21.0.12.1 / Windows 11
prerequisites:

  - ../../01-roadmap/phase-plan.md
  - thread-pool-executor.md
updated: 2026-12-21
---

# 线程池拒绝策略与背压边界

## 学习目标

能区分 Abort / CallerRuns / Discard / DiscardOldest 四种内置策略的行为，能针对业务设计自定义拒绝策略，并能说明“背压”与“静默丢弃”的风险差异。

## 前置检查

1. `CallerRunsPolicy` 是谁在执行任务？有什么副作用？
2. `DiscardPolicy` 丢任务后调用方能知道吗？
3. 为什么生产常自定义拒绝策略？
4. 无界 `LinkedBlockingQueue` 会让拒绝策略生效吗？

## 原理与架构

`ThreadPoolExecutor.reject(command)` 在队列满且线程数达 `maximumPoolSize` 时被调用。内置策略：

- `AbortPolicy`（默认）：抛 `RejectedExecutionException`；
- `CallerRunsPolicy`：在调用线程执行，形成反压；但会拖慢提交线程（如 Tomcat 线程）；
- `DiscardPolicy`：静默丢弃；
- `DiscardOldestPolicy`：丢弃队列最旧任务后重试提交。

自定义策略通常：记录指标/日志、返回明确错误码、必要时降级或转异步补偿。

## 源码定位

`ThreadPoolExecutor.RejectedExecutionHandler` 内部类在 JDK 21.0.12.1 `java.base/java/util/concurrent/ThreadPoolExecutor.java`；`reject()` 方法仅在 `execute()` 末尾调用。未逐行引用源码，行为依据已核对的线程池源码与实验（E01 E3）。

## 最小实现

实验 [E01 thread-pool](../../10-projects/project-04-performance-lab/thread-pool/README.md) 的 E3 断言：core=1、max=2、queue=1、AbortPolicy，提交 4 个任务，`rejected=1`。
自定义策略示例（伪代码，未在本仓库编译）：

```java
new RejectedExecutionHandler() {
    public void rejectedExecution(Runnable r, ThreadPoolExecutor e) {
        metrics.counter("thread_pool_rejected").increment();
        throw new BizException(ErrorCode.QUEUE_FULL);
    }
}
```

## 业务场景

- 适用：IO 密集异步任务、通知/索引/日志异步化。
- 不适用：核心交易链路依赖线程池拒绝作为唯一限流手段（还需上游限流/熔断）。
- 规模：线程池队列与线程数、下游能力一起评估。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 使用无界队列 | 拒绝永不触发，内存堆积 OOM | 有界队列 + 合理拒绝 |
| CallerRuns 在 Web 线程 | 接口 RT 抖动 | 评估调用线程；或用有界队列+快速失败 |
| Discard 无日志 | 任务静默丢失 | 自定义策略 + 指标告警 |
| 拒绝后重试无幂等 | 重复执行 | 幂等键 |

## 性能

拒绝路径是快速失败，不产生线程创建；CallerRuns 会占用调用线程，吞吐受限于调用线程。未做压测数据。

## 方案权衡

| 策略 | 行为 | 代价 | 适用 |
|---|---|---|---|
| Abort | 抛异常 | 调用方需处理 | 默认/核心链路 |
| CallerRuns | 调用线程执行 | 反压调用方 | 可容忍 RT 下降 |
| Discard | 静默丢弃 | 任务丢失 | 非核心可丢任务 |
| 自定义 | 指标+错误码 | 需维护 | 生产推荐 |

## 项目映射

- [交易项目](../../10-projects/project-01-trading-platform/README.md) 异步通知/索引线程池使用自定义拒绝策略；核心下单链路不依赖线程池拒绝。
- [调度项目](../../10-projects/project-02-distributed-scheduler/README.md) Worker 执行线程池需隔离与拒绝指标。

## 验收

- 资产：E01 E3 已 PASS（`rejected=1`）；本文 draft 为源码+理论。
- 个人：能针对给定场景选择策略并说明对调用线程/业务的影响。

## 演进与复盘

需要时改为 `ArrayBlockingQueue` + 指标 + 动态参数；遗留：未做 CallerRuns 在 Web 线程下的实测。
