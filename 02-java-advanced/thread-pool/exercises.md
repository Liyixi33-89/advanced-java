# ThreadPoolExecutor 练习（先做题，再看文档订正）

> **答案不在这里。** 先写预测，再运行实验，最后对照 [知识文档](thread-pool-executor.md) 订正。把不会的写“待确认”。

## 运行前预测：E1～E5

| 实验 | 配置 | 你的预测（填写） |
|---|---|---|
| E1 | core=2, max=4, LinkedBlockingQueue(10)，提交 3 个阻塞任务 | 线程数？队列数？ |
| E2 | core=2, max=4, queue=2，先提交 4 个再提交 1 个 | 两次观测分别是多少？ |
| E3 | core=1, max=2, queue=1, AbortPolicy，提交 4 个 | 第几个被拒绝？ |
| E4 | core=1, max=2, SynchronousQueue, keepAlive=300ms，2 个阻塞任务 | 峰值线程数？释放后？ |
| E5 | core=1, max=1, `execute()` 抛异常的任务 | 异常去哪了？线程还在吗？ |

## 练习题

1. **原理**：为什么 JDK 21 的 `execute()` 在 `workQueue.offer()` 成功之后还要二次检查 `ctl`？它防的是哪种竞态？
2. **原理**：`addWorker(command, true)` 与 `addWorker(command, false)` 的计数上限分别是什么？CAS 失败后会怎样？
3. **边界**：`corePoolSize=2, max=4`，使用无界 `LinkedBlockingQueue`。此时 `max` 会不会生效？队列和内存有什么风险？
4. **边界**：`SynchronousQueue` 与容量为 1 的 `LinkedBlockingQueue` 在“第 2 个任务到来时”的行为差别是什么？
5. **异常**：`execute()` 提交的任务抛 `RuntimeException`，`runWorker` 里发生了什么？为什么还能继续执行后续任务？
6. **异常**：`submit()` 提交同样的任务，异常在哪里能看到？`Future.get()` 会怎样？
7. **选型**：`CallerRunsPolicy` 作为拒绝策略如何形成背压？它在高延迟任务上有什么危险？
8. **调优**：`allowCoreThreadTimeOut(true)` 与默认值的差别是什么？什么场景该开？
9. **工程场景**：某订单服务用 `Executors.newFixedThreadPool(8)`，流量高峰时接口 P99 从 50ms 涨到 5s，Full GC 频繁。请给出诊断步骤、根因假设和验证方法，**不要直接改参数**。
10. **治理**：为线程池设计可观测性与回退方案：至少列出要监控的 4 个指标、拒绝后的降级路径、参数变更的 ADR 要点与撤回条件。

## 提交要求

- 写清每题的依据：理论 / 源码（版本+行号）/ 实验（命令+输出）。
- 第 9、10 题没有标准答案，按场景与证据给结论。
- 完成后按 [验收模板](../../.ai/templates/assessment.md) 自评等级，不要自己改成 completed。
