# Java 底层与性能工程

> 状态：**正文已建**（10 个专题入口均有 draft/experimentally-verified 正文）；个人学习与能力验收仍待完成，见 [学习进度](../01-roadmap/learning-progress.md)。

## 定位

研究 JVM、并发、内存模型与性能分析的底层机制。与 [07-performance-engineering](../07-performance-engineering/README.md) 的边界：**机制在 02，容量评估与压测实验在 07**；同一主题只保留一处正文真源。

## 前置

- [治理规则](../00-governance/README.md)
- [阶段计划](../01-roadmap/phase-plan.md)
- [ThreadPoolExecutor 试点任务](thread-pool/task.md)

## 学习顺序

1. 试点：ThreadPoolExecutor（前置 → 调用链 → 5 个实验 → 练习 → 答辩）
2. Java Memory Model / happens-before
3. 并发与 JUC：AQS、CAS、锁优化
4. JVM：内存结构、对象分配、G1 / ZGC 适用边界
5. 虚拟线程与传统线程池的取舍
6. JFR、async-profiler、火焰图与源码分析

> 一次只推进一个知识点，完成闭环再扩充。不要批量生成正文。

## 主题索引

| 主题 | 状态 | 入口 |
|---|---|---|
| ThreadPoolExecutor | experimentally-verified（仅资产；个人待验收） | [知识文档](thread-pool/thread-pool-executor.md) / [任务](thread-pool/task.md) / [练习](thread-pool/exercises.md) |
| jvm | draft | [JFR/G1/ZGC 调优](jvm/jfr-g1-zgc-tuning.md) |
| java-memory-model | draft | [JMM 可见性](java-memory-model/jmm-visibility.md)（E02 实验） |
| concurrency | draft | [ConcurrentHashMap](concurrency/concurrenthashmap-internals.md)、[ThreadLocal](concurrency/threadlocal-memory-leak.md) |
| juc | draft | [AQS](juc/aqs-shared-lock.md)、[CompletableFuture](juc/completablefuture-async.md) |
| thread-pool | 试点中 | [ThreadPoolExecutor](thread-pool/thread-pool-executor.md)、[拒绝策略](thread-pool/threadpool-rejection-policy.md) |
| virtual-threads | experimentally-verified | [虚拟线程 vs 平台线程](virtual-threads/virtual-threads-vs-platform.md)（E07） |
| performance-analysis | draft | [Java 性能分析](performance-analysis/performance-analysis-java.md) |
| source-code-analysis | draft | [源码阅读方法](source-code-analysis/source-code-reading-method.md) |
| class-loading | draft | [类加载机制与双亲委派](class-loading/class-loading-mechanism.md) |
| dynamic-proxy | draft | [动态代理与字节码增强](dynamic-proxy/dynamic-proxy-bytecode.md) |
| bytecode | draft | [字节码与类文件结构](bytecode/bytecode-internals.md) |
| java-io | draft | [Java IO 模型：BIO/NIO/AIO 与零拷贝](java-io/nio-io-models.md) |
| spring-ioc | draft | [Spring IoC 容器与 BeanDefinition](spring-ioc/spring-ioc-container.md) |
| spring-aop-tx | experimentally-verified | [Spring AOP 与声明式事务原理](spring-aop-tx/spring-aop-transaction.md)（E16） |
| spring-boot-autoconfig | draft | [Spring Boot 自动配置与启动流程](spring-boot-autoconfig/spring-boot-autoconfiguration.md) |
| jdbc-hikari | experimentally-verified | [JDBC 与 HikariCP 连接池](jdbc-hikari/jdbc-hikaricp.md)（E19） |
| network-tcp | draft | [TCP/HTTP 与网络故障排查](network-tcp/tcp-http-troubleshooting.md) |
| linux-os | draft | [Linux 与操作系统基础](linux-os/linux-os-basics.md) |

## 本模块 Gate

引用 [质量 Gate](../00-governance/quality-gates.md)。本模块特有验收：能复现并解释线程数、队列、拒绝、线程回收行为；能定位 CPU/内存/GC 问题；核心目标 L4，专项可到 L5。

## 关联项目

- [性能实验室](../10-projects/project-04-performance-lab/thread-pool/README.md)：线程池实验的唯一实现载体。
- 交易与调度项目复用机制，不重写线程池正文。

## 目录入口（仅索引）

- [jvm](jvm/README.md)
- [java-memory-model](java-memory-model/README.md)
- [concurrency](concurrency/README.md)
- [juc](juc/README.md)
- [thread-pool](thread-pool/README.md)
- [virtual-threads](virtual-threads/README.md)
- [performance-analysis](performance-analysis/README.md)
- [source-code-analysis](source-code-analysis/README.md)
- [class-loading](class-loading/README.md)
- [dynamic-proxy](dynamic-proxy/README.md)
- [bytecode](bytecode/README.md)
- [java-io](java-io/README.md)
- [spring-ioc](spring-ioc/README.md)
- [spring-aop-tx](spring-aop-tx/README.md)
- [spring-boot-autoconfig](spring-boot-autoconfig/README.md)
- [jdbc-hikari](jdbc-hikari/README.md)
- [network-tcp](network-tcp/README.md)
- [linux-os](linux-os/README.md)
