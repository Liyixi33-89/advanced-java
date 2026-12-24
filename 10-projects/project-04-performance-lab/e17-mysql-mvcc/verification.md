# 验证报告：E17 · MySQL MVCC 与隔离级别

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-24 |
| 状态 | PASS（资产；个人待评审） |
| 环境 | Windows 11 / amd64；Temurin OpenJDK 21；MySQL 8.0.45（临时实例 13306，InnoDB）；mysql-connector-j 8.3.0 |
| 命令 | `powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e17-e18-mysql.ps1` |
| 入口 | `lab.mvcc.MvccIsolationLab` |

## 断言结果（原始输出摘录）

```text
ASSERT rcSeesCommitted OK first=100 second=200
ASSERT rrSnapshotStable OK first=100 second=100
ASSERT rrUpdateCurrentRead OK first=100 final=160 snapshotInTx=160
ASSERT rrForUpdateCurrentRead OK forUpdate=300
ASSERT phantomSnapshotVsCurrent OK before=2 snapshotAfter=2 currentAfter=3
ASSERT longTrxVisibleInInnodbTrx OK runningTrx=1
RESULT PASS E17
```

## 结论

- RC 与 RR 的快照差异被复现（RC 读到 200，RR 保持 100）；
- RR 下 UPDATE 为当前读，基于最新已提交值（160 = 150 + 10），说明快照读与当前读是两套语义；
- RR 下 `FOR UPDATE` 当前读看到 B 提交的 300 与新增的第 3 行；普通读保持 2 行（无快照幻读）；
- 长事务在 `innodb_trx` 中可见。

## 过程中发现与修正

- 初始断言把 `snapshotInTx` 期望写成 100，实际事务内普通读能看到**自己**的更新（160）——RR 只隔离其它事务，不隔离自身；
- `SELECT COUNT(*) ... FOR UPDATE` 在聚合下语义不直观，改为逐行计数。

## 局限

单机语义验证，不是并发压测；未覆盖 RC 的间隙锁行为、锁等待矩阵与死锁（见 E18）。
