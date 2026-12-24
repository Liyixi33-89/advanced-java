---
topic-id: java-deep-dive-qa
stage: L-P1
status: draft
target-level: L4
evidence: experiment + theory + source-verified
env: Temurin OpenJDK 21.0.12.1 / Windows 11；证据来自 E01～E07、E16～E19
prerequisites:

  - ../README.md
  - ../../02-java-advanced/thread-pool/thread-pool-executor.md
updated: 2026-12-24
---

# Java 深度答辩题（每题附仓库证据）

> 规则：每个回答必须能追到知识正文或实验证据；数字必须注明来源；**未验证的写「未验证」**，不编造。

## 线程池与并发

### Q1：线程池 `corePoolSize` 满了之后，任务去哪里？队列满了之后呢

- `corePoolSize` 满 → 入阻塞队列（`workQueue.offer`）→ 队列满 → 创建非核心线程到 `maximumPoolSize` → 仍满 → 执行拒绝策略（`RejectedExecutionHandler`）。
- 证据：[E01 线程池运行机制](../../10-projects/project-04-performance-lab/thread-pool/verification.md)（core/queue/max/拒绝/回收/异常替换全部断言 PASS）。
- 边界：`SynchronousQueue` 不入队直接建线程；`LinkedBlockingQueue` 无界时 `maximumPoolSize` 不会触发。

### Q2：`ThreadPoolExecutor` 为什么用 `ctl` 一个 int 同时表示线程数和状态

- 高 3 位存 `RUNNING/SHUTDOWN/STOP/TIDYING/TERMINATED`，低 29 位存 `workerCount`，一次 CAS 同时改状态与计数，避免竞态。
- 证据：`02-java-advanced/thread-pool/thread-pool-executor.md` 源码定位（JDK 21 `ThreadPoolExecutor#ctl`）。

### Q3：虚拟线程和平台线程池怎么取舍

- 虚拟线程适合 IO 密集型（高阻塞），平台线程池适合 CPU 密集型（需限制并发度）。
- 证据：[E07 虚拟线程 vs 平台线程](../../10-projects/project-04-performance-lab/e07-virtual-threads/verification.md) PASS。
- 边界：虚拟线程有 pinning（`synchronized` 块内阻塞会让载体线程被占住）、需要控制创建速率与连接池（不能无限建连）。

### Q4：`synchronized` 与 `ReentrantLock` 的差异

- 可中断、超时、公平锁、多条件队列（`Condition`）只有 `ReentrantLock` 支持；`synchronized` 是 JVM 内置监视器（monitorenter/monitorexit）。
- 证据：[E03 锁竞争](../../10-projects/project-04-performance-lab/e03-lock-contention/verification.md)、`02-java-advanced/juc/aqs-shared-lock.md`。

### Q5：`ConcurrentHashMap` 为什么读不加锁

- `Node.value` 与 `Node.next` 是 `volatile`，读走无锁路径；写用 `CAS`/`synchronized` 锁桶头；扩容时 `ForwardingNode` 引导到新表；计数用 `baseCount + CounterCell[]` 分段累加。
- 证据：`02-java-advanced/concurrency/concurrenthashmap-internals.md`。

### Q6：`ThreadLocal` 为什么会内存泄漏

- `Entry` 的 key 是弱引用（`ThreadLocal`）、value 是强引用；线程池线程长期存活 → key 被回收后 value 仍挂在 `Thread.threadLocals` 数组里，直到 `remove()` 或被覆盖。
- 证据：`02-java-advanced/concurrency/threadlocal-memory-leak.md`；证据级别：theory（未做独立实验）。

## JVM 与诊断

### Q7：CPU 100% 怎么定位

- `top -H` 找高 CPU 线程 → `printf '%x'` 转 16 进制 → `jstack` 找对应线程栈。
- 证据：[E04 CPU 热点](../../10-projects/project-04-performance-lab/e04-cpu-hotspot/verification.md)（JFR 采样定位热点）PASS。

### Q8：怎么定位内存泄漏

- `jcmd` 直方图 → `jmap -dump` 堆转储 → MAT 看支配树/引用链。
- 证据：[E05 内存泄漏](../../10-projects/project-04-performance-lab/e05-memory-leak/verification.md) PASS。

### Q9：G1 与 ZGC 的取舍

- G1 面向堆大小 `-XX:MaxHeapSize`、分 Region、可设停顿目标（`MaxGCPauseMillis`）；ZGC 并发回收、停顿亚毫秒级但吞吐与内存开销更大。
- 证据：E06（G1 vs ZGC 日志对比）、`02-java-advanced/jvm/jfr-g1-zgc-tuning.md`。

## 事务与连接池（有实测证据）

### Q10：`@Transactional` 什么时候会失效

- 自调用（`this.method()`）、`private`/`final` 方法、异常被吞（事务已标记 rollback-only，提交抛 `UnexpectedRollbackException`）、跨线程/`@Async`、类未被 Spring 管理。
- 证据：[E16](../../10-projects/project-04-performance-lab/e16-spring-tx/verification.md) 的 `selfInvocationBypassesProxy`、`privateTransactionalIgnored`、`catchInnerRollbackOnlyThrowsOnCommit` 三组断言 PASS。

### Q11：REQUIRED 与 REQUIRES_NEW 区别

- REQUIRED 加入当前事务（外层回滚则一起回滚）；REQUIRES_NEW 挂起外层、新建独立事务（外层回滚不影响内层已提交）。
- 证据：E16 `requiredJoinsOuterRollback` / `requiresNewSurvivesOuterRollback`。

### Q12：受检异常会回滚吗

- 默认不回滚（Spring 只对 `RuntimeException`/`Error` 回滚）；需要 `@Transactional(rollbackFor = Exception.class)`。
- 证据：E16 `checkedExceptionCommitsByDefault` / `rollbackForRollsBackChecked`。

### Q13：HikariCP 连接池耗尽的表现

- `SQLTransientConnectionException: Connection is not available`（`connectionTimeout` 超时），不是 SQL 超时。
- 证据：[E19](../../10-projects/project-04-performance-lab/e19-hikari-pool/verification.md)（第 3 个连接 817ms 超时；泄漏耗尽后归还即恢复）。

### Q14：`connectionTimeout` 与 `innodb_lock_wait_timeout`、`socketTimeout` 的区别

- 借连接超时（池层，E19 实测）、锁等待超时（DB 行锁，[E18](../../10-projects/project-04-performance-lab/e18-mysql-deadlock/verification.md) 实测 1205 约 1s）、网络读取超时（JDBC 驱动层）。

## 自我检查清单

- 每条回答能否说出「证据在哪」？说不出 = 还没掌握。
- 数字是否明确来源与边界（本机/单机/微基准）？
- 有没有把「本机实验」说成「生产结论」？（[00-governance/quality-gates.md](../../00-governance/quality-gates.md) 禁止）

## 关联

- [E01～E19 实验路线](../../10-projects/project-04-performance-lab/experiment-roadmap.md)
- [02-java-advanced 模块](../../02-java-advanced/README.md)
