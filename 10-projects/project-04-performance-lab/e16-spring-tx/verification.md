# 验证报告：E16 · Spring 事务传播与事务失效

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-24 |
| 状态 | PASS（资产；个人待评审） |
| 环境 | Windows 11 / amd64；Temurin OpenJDK 21；MySQL 8.0.45（临时实例 13306）；Spring Framework 6.1.6（CGLIB 代理）；HikariCP 5.0.1；mysql-connector-j 8.3.0 |
| 命令 | `powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e16-spring-tx.ps1` |
| 入口 | `lab.tx.TransactionPropagationLab` |

## 断言结果（原始输出摘录）

```text
ASSERT proxyApplied OK outerProxy=true selfProxy=true
ASSERT requiredJoinsOuterRollback OK outer=false inner=false
ASSERT requiresNewSurvivesOuterRollback OK outer=false inner=true
ASSERT catchInnerRollbackOnlyThrowsOnCommit OK unexpectedRollback=true outer=false inner=false after=false
ASSERT nestedSavepointRollsBackOnlyNested OK outer=true nested=false after=true
ASSERT checkedExceptionCommitsByDefault OK outer=true inner=true
ASSERT rollbackForRollsBackChecked OK outer=false inner=false
ASSERT selfInvocationBypassesProxy OK selfCallRow=true directRow=false
ASSERT privateTransactionalIgnored OK row=true
ASSERT transactionalIsBoundaryWithoutOuter OK row=false
RESULT PASS E16
E16 exit=0
```

## 结论

10 条断言全部成立，事务传播与失效行为与 Spring 文档一致：

- 传播：REQUIRED 加入外层；REQUIRES_NEW 独立；NESTED 保存点；catch 内层异常后提交抛 `UnexpectedRollbackException`；
- 回滚规则：受检异常默认不回滚，`rollbackFor=Exception.class` 时回滚；
- 失效场景：自调用、private 方法上的 `@Transactional` 不生效；无外层事务时注解方法自身是边界。

## 过程中修复的问题

1. 初版 `assertEquals(Connection,int,String)` 辅助方法无实际作用，改为直接读取并断言；
2. 最初把 `snapshotInTx` 期望写成 100（认为事务内普通读看不到自己的修改）——实际事务内可见自己的修改（160），断言改为 `first==100 && final==160`。

## 局限

未验证并发隔离（E17 覆盖）、`TransactionSynchronization`、异步事务与分布式事务。
