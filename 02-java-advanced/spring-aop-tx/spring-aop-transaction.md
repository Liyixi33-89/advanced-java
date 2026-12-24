---
topic-id: spring-aop-transaction
stage: L-P1
status: experimentally-verified
target-level: L4
evidence: theory + source-verified + experiment
env: Spring Framework 6.1.6 / Spring Boot 3.2.5 / MySQL 8.0.45 / Temurin OpenJDK 21.0.12.1
prerequisites:

  - ../../01-roadmap/phase-plan.md
  - ../dynamic-proxy/dynamic-proxy-bytecode.md
updated: 2026-12-24
---

# Spring AOP 与声明式事务原理

## 学习目标

能解释 `@Transactional` 的实现链（代理 → `TransactionInterceptor` → `PlatformTransactionManager` → 连接绑定 `TransactionSynchronizationManager`）、七种传播行为语义、回滚规则（默认只回滚 `RuntimeException`/`Error`），并能定位「事务失效」的常见原因。

## 前置检查

1. `@Transactional` 是如何被代理拦截的？`TransactionInterceptor` 在什么时机开启/提交事务？
2. `REQUIRED` 与 `REQUIRES_NEW` 在「外层回滚」时的差异？`NESTED` 保存点什么时候可用？
3. 内层 `REQUIRED` 抛异常被外层 catch，为什么提交时抛 `UnexpectedRollbackException`？
4. 哪些情况 `@Transactional` 会失效？（至少说出 4 种）
5. 事务与数据库连接是如何绑定的？为什么同一事务内的 `JdbcTemplate` 拿到的是同一个连接？

## 原理与架构

- **代理链**：`@EnableTransactionManagement` 注册 `BeanFactoryTransactionAttributeSourceAdvisor`；`@Transactional` 方法被 AOP 代理拦截，进入 `TransactionInterceptor#invoke`。
- **TransactionInterceptor** → `TransactionAspectSupport#invokeWithinTransaction`：获取 `TransactionAttribute`（传播、隔离、超时、只读写、rollbackFor）→ `PlatformTransactionManager#getTransaction` 开启或加入事务 → 执行目标方法 → 正常 `commit`，异常按回滚规则 `rollback`。
- **事务与连接绑定**：`DataSourceTransactionManager` 把连接放入 `TransactionSynchronizationManager` 的 `ThreadLocal`（`resources`），同线程内的 `JdbcTemplate` 复用该连接，因此 `@Transactional` 是**线程绑定**的——跨线程/异步不生效。
- **传播行为**（7 种）：`REQUIRED`（默认，加入或新建）、`REQUIRES_NEW`（总是新建、挂起外层）、`NESTED`（保存点，依赖 `nestedTransactionAllowed`）、`SUPPORTS`、`NOT_SUPPORTED`、`MANDATORY`、`NEVER`。
- **回滚规则**：默认只对 `RuntimeException` 与 `Error` 回滚；受检异常不回滚（需 `rollbackFor = Exception.class`）。
- **失效场景**：自调用（`this.method()` 绕过代理，E16 已验证）、`private`/`final` 方法（E16 已验证）、异常被吞（事务已标记 rollback-only，提交抛 `UnexpectedRollbackException`，E16 已验证）、跨线程/`@Async`（ThreadLocal 不传递）、类未被 Spring 管理、数据库引擎不支持事务（如 MyISAM）。
- **`TransactionSynchronizationManager`**：`TransactionSynchronization` 回调（`afterCommit`/`afterCompletion`）用于提交后发消息（Outbox 场景）。

```mermaid
flowchart TD
  A["调用 @Transactional 方法"] --> B["AOP 代理 TransactionInterceptor"]
  B --> C["getTransaction (按传播行为)"]
  C --> D["绑定连接到 ThreadLocal"]
  D --> E["执行目标方法"]
  E --> F{"异常?"}
  F -->|否| G["commit / afterCommit 回调"]
  F -->|是| H{"回滚规则匹配?"}
  H -->|是| I["rollback"]
  H -->|否| J["commit"]
```

## 源码定位

| 版本 | 类 / 方法 | 源码路径 | 核对状态 |
|---|---|---|---|
| Spring Framework 6.1.6 | `TransactionInterceptor#invoke` | `org.springframework.transaction.interceptor.TransactionInterceptor` | 资料索引 |
| Spring Framework 6.1.6 | `TransactionAspectSupport#invokeWithinTransaction` | `org.springframework.transaction.interceptor.TransactionAspectSupport` | 资料索引 |
| Spring Framework 6.1.6 | `TransactionSynchronizationManager` | `org.springframework.transaction.support.TransactionSynchronizationManager` | 资料索引 |
| Spring Framework 6.1.6 | `DataSourceTransactionManager#doBegin` | `org.springframework.jdbc.datasource.DataSourceTransactionManager` | 资料索引 |

## 最小实现

- 代码位置：[E16 实验](../../10-projects/project-04-performance-lab/e16-spring-tx/src/main/java/lab/tx/TransactionPropagationLab.java)（Spring 6.1.6 CGLIB 代理 + 真实 MySQL 8.0.45）。
- 实验断言（10 项全部 PASS，见 [verification](../../10-projects/project-04-performance-lab/e16-spring-tx/verification.md)）：
  - `requiredJoinsOuterRollback`：REQUIRED 加入外层，外层回滚内层一起回滚；
  - `requiresNewSurvivesOuterRollback`：REQUIRES_NEW 外层回滚仍保留；
  - `catchInnerRollbackOnlyThrowsOnCommit`：吞内层异常后提交抛 `UnexpectedRollbackException`；
  - `nestedSavepointRollsBackOnlyNested`：NESTED 只回滚保存点；
  - `checkedExceptionCommitsByDefault` / `rollbackForRollsBackChecked`：受检异常回滚规则；
  - `selfInvocationBypassesProxy` / `privateTransactionalIgnored`：自调用与 private 失效。

## 业务场景

- 适用：单体/微服务中的数据库事务边界；Outbox 事务消息（把业务写入与 outbox 写入放同一事务）。
- 不适用：长时间事务（持锁、Undo 堆积，见 E17）；跨服务事务需 Saga/TCC 或最终一致。
- 规模假设：示例，非实测。

## 故障与边界

| 异常 | 触发条件 | 系统表现 | 恢复/规避 |
|---|---|---|---|
| 自调用事务失效 | 同类 `this.method()` | 数据未回滚 | 拆类、`AopContext.currentProxy()` |
| 吞内层异常提交报错 | 内层 REQUIRED 标记 rollback-only | `UnexpectedRollbackException` | 内层用 REQUIRES_NEW 或让异常传播 |
| 事务不跨线程 | `@Async`/新线程 | 子线程不在同一事务 | 事务边界内不要异步写；或用事务同步回调 |
| 长事务 | 事务内调 RPC/慢查询 | 锁等待、Undo 堆积、连接耗尽 | 缩小事务范围、拆事务 |
| 只读事务内写 | `readOnly=true` 写操作 | 取决于驱动/代理行为 | 明确只读与读写边界 |

## 性能

- 关注指标：事务持有时长、连接池等待、锁等待、Undo 历史长度。
- 实测数据：E16 只验证行为不测耗时；E17 验证长事务在 `innodb_trx` 可见。
- 成本与容量边界：事务越长占用连接与锁越久，连接池（HikariCP）易被耗尽（E19）。

## 方案权衡

| 方案 | 收益 | 代价/复杂度 | 运维与成本 | 适用边界 |
|---|---|---|---|---|
| `@Transactional` 声明式（本文） | 简洁、AOP 统一 | 自调用陷阱、边界不直观 | 低 | 单体 DB 事务 |
| `TransactionTemplate` 编程式 | 边界清晰、可控 | 代码冗余 | 低 | 复杂事务逻辑 |
| 分布式事务（Saga/TCC/Outbox） | 跨服务一致 | 补偿逻辑复杂 | 高 | 微服务 |

## 项目映射

- [E16 Spring 事务传播与失效](../../10-projects/project-04-performance-lab/e16-spring-tx/verification.md)：唯一实验载体。
- 交易项目 `OrderService`/`PaymentService` 的 `@Transactional`（下单 + Outbox 同事务）、调度 `JobService`、配置 `ConfigService` 均依赖本机制。

## 验收

- 机器：`tools/verify-e16-spring-tx.ps1`（10 条断言 PASS，exit 0）。
- 个人：能说出 7 种传播行为、回滚规则、4 种失效场景，并能对照 E16 断言解释。
- 判定人：学习者 + 评审。

## 演进与复盘

- 规模增长后的瓶颈：长事务持锁、连接池耗尽。
- 迁移与回退路径：声明式 → 编程式 `TransactionTemplate`。
- 技术债与下一步：补充 `TransactionSynchronization`（提交后发消息）实验。
