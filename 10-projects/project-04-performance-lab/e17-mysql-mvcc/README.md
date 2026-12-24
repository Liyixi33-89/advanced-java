# E17 · MySQL MVCC 与隔离级别

> 状态：**PASS**（真实 MySQL 8.0.45，两个独立连接；个人能力待评审）。

## 目标

验证 InnoDB 的 MVCC 行为与隔离级别差异（RR 为 MySQL 默认）：

| 断言 | 行为 |
|---|---|
| `rcSeesCommitted` | RC（读已提交）：A 事务内第二次普通读能看到 B 已提交的新值（100→200） |
| `rrSnapshotStable` | RR（可重复读）：A 建立快照后 B 修改并提交，A 普通读仍是旧值 100 |
| `rrUpdateCurrentRead` | RR 下 A 的 UPDATE 是当前读：基于 B 提交后的 150 加 10 得 160（快照读则是 100） |
| `rrForUpdateCurrentRead` | RR 下 `SELECT ... FOR UPDATE` 是当前读：看到 B 提交的 300 |
| `phantomSnapshotVsCurrent` | RR 下普通读范围保持 2 行（快照），`FOR UPDATE` 当前读能看到 B 新增的第 3 行 |
| `longTrxVisibleInInnodbTrx` | 长事务在 `information_schema.innodb_trx` 中可见（持有 ReadView） |

## 运行

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e17-e18-mysql.ps1
```

依赖临时 MySQL（13306）；不可达时 `BLOCKED` 退出 2。

## 结论

- RC 每次读都取最新已提交版本（语句级快照）；RR 在事务第一次一致性读时建立 ReadView，此后普通读都看该快照；
- RR 的 UPDATE / `FOR UPDATE` 是当前读：读取最新版本并加锁，所以能读到其它事务已提交的修改；
- RR 下普通读不出现幻读（快照），但当前读能看到新行（`FOR UPDATE` 会加间隙锁阻止后续插入）；
- 长事务持有 ReadView 会阻止 Undo purge，是线上常见隐患。

## 边界

- 仅验证语义，不是并发压测；未测 RR 与 RC 的锁范围差异（见 E18 与 `mvcc-next-key-lock.md`）。

实际输出见 [verification.md](verification.md)。
