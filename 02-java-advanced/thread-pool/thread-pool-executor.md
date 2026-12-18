---
topic-id: thread-pool-executor
stage: 试点
status: experimentally-verified
target-level: L4
evidence: source-verified + experiment
env: Temurin OpenJDK 21.0.12.1 / Windows 11 / 运行无第三方 Java 依赖；测试 JUnit Jupiter 5.12.2
prerequisites: [../../01-roadmap/phase-plan.md]
updated: 2026-12-18
---

# ThreadPoolExecutor：从参数到源码行为

## 学习目标

能够**预测**给定 `corePoolSize / maximumPoolSize / workQueue / RejectedExecutionHandler` 时任务会进入工作线程、队列还是被拒绝；能够解释为什么会这样，并说明异常与线程回收对生产系统的影响。

## 前置检查

1. `execute()` 与 `submit()` 在异常可见性上的差别是什么？
2. `corePoolSize` 是“启动时就创建这么多线程”吗？
3. 队列容量无限时会发生什么？`maximumPoolSize` 还起作用吗？
4. 任务抛出 `RuntimeException` 后，工作线程会怎样？
5. `shutdown()` 与 `shutdownNow()` 对正在执行的任务分别意味着什么？

> 以上问题先自己作答；未答出写“待确认”，不要跳过。

## 原理与架构

### 状态与决策顺序

`execute(command)` 的判定顺序（JDK 21 源码 `ThreadPoolExecutor.java:1339-1377`，已核对）：

1. `workerCountOf(c) < corePoolSize` → `addWorker(command, true)` 直接创建核心线程执行首任务。
2. 否则尝试 `workQueue.offer(command)`：
   - 入队成功后**再次检查**线程池状态；若已停止则回滚并拒绝；若此时没有工作线程则 `addWorker(null, false)`。
3. 入队失败（队列满或不支持等待）→ `addWorker(command, false)`；失败则 `reject(command)`。

关键推论：**默认策略是“先填满 core，再入队，队列满了才扩到 max”**。因此 `new LinkedBlockingQueue<>()`（无界）会让 `maximumPoolSize` 基本失效，堆积的是内存而不是线程。

### 关键调用链

| 方法 | 版本与位置 | 作用 |
|---|---|---|
| `execute(Runnable)` | JDK 21.0.12.1 `java.base/.../ThreadPoolExecutor.java:1339` | 三步决策与二次检查 |
| `addWorker(firstTask, core)` | 同上 `:901-962` | 检查 runState/workerCount，CAS 增计数，持 `mainLock` 加入 `workers`，再启动线程 |
| `runWorker(Worker)` | 同上 `:1123-1160` | 循环取任务，执行前后钩子，异常交给 `afterExecute` 后抛出，最终 `processWorkerExit` |
| `processWorkerExit` | 同上 `:997` | 清理工作线程；异常退出或数量不足时补线程 |

> **版本边界**：JDK 21 的 `addWorker` 使用 `container.start(t)`（`:953`），旧 JDK 常见写法是直接 `t.start()`。跨版本不要照搬源码片段。

### 并发边界

- `ctl` 把 runState 和 workerCount 打包在一个 `AtomicInteger`，状态与计数通过 CAS 一起变更。
- `workers` 集合由 `mainLock` 保护；`largestPoolSize` 的最大值是观测值，不等于容量承诺。
- `allowCoreThreadTimeOut(false)` 时 core 线程空闲也不会超时；非 core 线程超过 `keepAliveTime` 被回收。

## 源码定位

| 版本 | 类 / 方法 | 源码路径 | 核对状态 |
|---|---|---|---|
| Temurin 21.0.12.1 | `ThreadPoolExecutor#execute` | `lib/src.zip` → `java.base/java/util/concurrent/ThreadPoolExecutor.java:1339` | 本机已核对 |
| Temurin 21.0.12.1 | `#addWorker` | 同上 `:901-962` | 本机已核对 |
| Temurin 21.0.12.1 | `#runWorker` | 同上 `:1123-1160` | 本机已核对 |
| Temurin 21.0.12.1 | `#processWorkerExit` | 同上 `:997` | 本机已核对 |

## 最小实现

- 代码：[ThreadPoolLab.java](../../10-projects/project-04-performance-lab/thread-pool/src/main/java/lab/threadpool/ThreadPoolLab.java)
- 编译与运行：[实验 README](../../10-projects/project-04-performance-lab/thread-pool/README.md)
- 无第三方依赖；环境版本见 [版本政策](../../00-governance/version-policy.md)。

## 业务场景

- **适用**：需要明确控制并发度、队列边界和拒绝行为的后台任务、异步编排、批处理。
- **不适用**：无界队列 + 不可控提交速率；把线程池当“无限缓冲”；用 `Executors.newFixedThreadPool` 的隐式无界队列而不做容量评估。
- **规模假设**：本次实验是单机机制验证，**没有**容量或 QPS 结论；任何生产容量必须另做压测，见 [07-performance-engineering](../../07-performance-engineering/README.md)。

## 故障与边界

| 异常 | 触发条件 | 系统表现 | 恢复 / 规避 |
|---|---|---|---|
| 拒绝 | 队列满且达到 max | `RejectedExecutionHandler` 被调用，`execute()` 不抛异常（自定义 handler）或抛 `RejectedExecutionException`（AbortPolicy） | 有界队列 + 明确拒绝策略 + 调用方降级/重试；不要用无界队列把问题推给内存 |
| 任务异常 | `execute()` 的任务抛 `Throwable` | `runWorker` 调用 `afterExecute(task, ex)` 后重抛，线程终止并由 `processWorkerExit` 补线程 | 用 `submit()` 收集 `Future`，或在 `afterExecute` 记录；不要假定“任务挂了线程池就废了” |
| 队列堆积 | 生产速率 > 消费速率 | 延迟上升、内存增长、拒绝率上升 | 有界队列 + 背压 + 监控队列深度与等待时长 |
| 取消 | `shutdownNow()` 只发中断 | 不响应中断的任务仍会跑完；结果不可靠 | 协作式取消 + 超时 + 外部终止手段 |
| 线程泄漏 | 任务阻塞且无超时 | worker 无法回收，队列超时 | 阻塞操作必须带超时，线程池命名便于诊断 |

## 性能

- 关注指标：成功吞吐、拒绝率、队列深度、任务等待时长、P99 延迟、线程数。
- 本次实验**没有**吞吐/延迟压测数据；[验证报告](../../10-projects/project-04-performance-lab/thread-pool/verification.md)只证明行为断言。
- 容量结论不能由本实验推导；需要端到端压测与原始数据。

## 方案权衡

| 方案 | 收益 | 代价 / 复杂度 | 适用边界 |
|---|---|---|---|
| 显式 `ThreadPoolExecutor` + 有界队列 | 并发度、队列、拒绝、回收都可控 | 参数需评估，拒绝要处理 | 生产后台任务（本文方案） |
| `Executors.newFixedThreadPool` | 简单 | 默认无界 `LinkedBlockingQueue`，堆积不可控 | 受控小任务、明确知晓风险 |
| `Executors.newCachedThreadPool` | 弹性伸缩 | max 近似无限，可能创建大量线程 | 短生命周期、低并发、有超时 |
| 虚拟线程（JDK 21） | 阻塞任务成本低 | 背压与资源治理方式不同，见 `virtual-threads`（待学习） | IO 密集且能接受新模型 |

## 项目映射

- 唯一实验载体：[性能实验室](../../10-projects/project-04-performance-lab/thread-pool/README.md)。
- 交易/调度项目复用本机制，不重写线程池正文。

## 验收

- **机器**：`powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-thread-pool.ps1`；E1～E5 退出码 0，NEG 非零。另 `mvn -o -B -f 10-projects/project-04-performance-lab/thread-pool/pom.xml verify` 执行 JUnit 7 项行为测试通过。原始输出见 [验证报告](../../10-projects/project-04-performance-lab/thread-pool/verification.md)。
- **个人**：先答前置题并预测 E1～E5，再独立完成实验与 [练习](exercises.md)，最后按 [验收标准](../../01-roadmap/assessment-standard.md)答辩。机器通过不代表个人等级。

## 演进与复盘

- 规模增长后的瓶颈：有界队列拒绝率上升、锁竞争、上下文切换、下游连接池耗尽；需要先定位再调参。
- 迁移与回退：调整参数需可回退；用 ADR 记录原因、代价、撤回条件（模板见 [adr.md](../../.ai/templates/adr.md)）。
- 本次试点发现：第一版实验把“任务开始数”误判为全部启动，忘记队列里的任务不会执行——这正说明**预测要先于运行**，且断言必须基于真实状态而不是想象。已修正并记录在验证报告中。
