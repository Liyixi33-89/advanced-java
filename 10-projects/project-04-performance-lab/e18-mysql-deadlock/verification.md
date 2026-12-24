# 验证报告：E18 · MySQL 死锁与锁等待

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-24 |
| 状态 | PASS（资产；个人待评审） |
| 环境 | Windows 11 / amd64；Temurin OpenJDK 21；MySQL 8.0.45（临时实例 13306，InnoDB）；mysql-connector-j 8.3.0 |
| 命令 | `powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e17-e18-mysql.ps1` |
| 入口 | `lab.deadlock.DeadlockLockLab` |

## 断言结果（原始输出摘录）

```text
ASSERT sameOrder OK outcome=null s1=120 s2=120
ASSERT oppositeOrderDeadlock OK errA=<empty> errB=1213:Deadlock found when trying to get lock; try restarting
ASSERT lockWaitTimeout OK code=1205 waitedMs=1011
ASSERT uniqueConflictWait OK err= balance=2
ASSERT oppositeOrderDeadlock OK errA=<empty> errB=1213:Deadlock found when trying to get lock; try restarting
ASSERT deadlockLogged OK statusLength=6837
RESULT PASS E18
```

## 结论

- 相同加锁顺序无死锁，两事务均成功（1、2 行各加 20 → 120）；
- 相反加锁顺序触发死锁，B 被回滚（1213），A 提交成功；
- `innodb_lock_wait_timeout=1` 时等待约 1 秒返回 1205（1011ms 实测）；
- 唯一键冲突为等待而非死锁：A 回滚后 B 成功写入；
- `SHOW ENGINE INNODB STATUS` 记录了 `LATEST DETECTED DEADLOCK`（statusLength=6837）。

## 局限

未测间隙锁范围、高并发死锁率、重试策略效果。
