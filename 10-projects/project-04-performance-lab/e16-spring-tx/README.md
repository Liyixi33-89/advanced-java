# E16 · Spring 事务传播与事务失效

> 状态：**PASS**（真实 MySQL 8.0.45 + Spring 6.1.6 CGLIB 代理，个人能力待评审）。

## 目标

用真实 Spring 容器 + MySQL 验证事务传播行为与常见「`@Transactional` 失效」场景：

| 断言 | 行为 |
|---|---|
| `proxyApplied` | 服务被 Spring AOP 代理 |
| `requiredJoinsOuterRollback` | REQUIRED 加入外层事务，外层回滚 → 内层一起回滚 |
| `requiresNewSurvivesOuterRollback` | REQUIRES_NEW 独立事务，外层回滚 → 内层已提交数据保留 |
| `catchInnerRollbackOnlyThrowsOnCommit` | 内层 REQUIRED 抛异常被外层 catch → 提交时抛 `UnexpectedRollbackException`，全部回滚 |
| `nestedSavepointRollsBackOnlyNested` | NESTED 保存点：内层异常被 catch → 只回滚保存点，外层提交成功 |
| `checkedExceptionCommitsByDefault` | 受检异常默认不回滚（Spring 默认只回滚 RuntimeException/Error） |
| `rollbackForRollsBackChecked` | `rollbackFor = Exception.class` 时受检异常也回滚 |
| `selfInvocationBypassesProxy` | 同类 `this.method()` 自调用绕过代理 → `@Transactional` 失效，异常后数据仍在 |
| `privateTransactionalIgnored` | private 方法上的 `@Transactional` 无效 |
| `transactionalIsBoundaryWithoutOuter` | 无外层事务时 `@Transactional` 方法自身就是事务边界 |

## 运行

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e16-spring-tx.ps1
```

依赖本机临时 MySQL（13306）与 `~/.m2` 中的 Spring 6.1.6 / HikariCP 5.0.1 / MySQL 驱动；MySQL 不可达时脚本输出 `E16 BLOCKED` 并退出 2。

## 结论（对应知识）

- 传播行为差异是「外层回滚对内层数据的影响」的根源，REQUIRES_NEW 与 REQUIRED 在超时/回滚/连接占用上的取舍不同；
- 内层 REQUIRED 抛异常被外层吞掉并不会阻止回滚——事务已被标记 rollback-only，提交时抛 `UnexpectedRollbackException`；
- 自调用与 private 方法不经代理，是最常见的 `@Transactional` 失效原因；
- NESTED 依赖 JDBC 保存点（`setNestedTransactionAllowed(true)`），仅对 DataSourceTransactionManager 生效。

## 边界

- 只验证传播行为与失效场景，未验证并发事务隔离（见 E17）、分布式事务（Outbox 见 E15/ADR-004）；
- 未测 `@Transactional` 在异步线程、`@Async`、`TransactionTemplate` 下的行为。

实际输出见 [verification.md](verification.md)。
