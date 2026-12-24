# E18 · MySQL 死锁与锁等待

> 状态：**PASS**（真实 MySQL 8.0.45，两个并发连接；个人能力待评审）。

## 目标

| 断言 | 行为 |
|---|---|
| `sameOrderNoDeadlock` | 两事务按相同顺序更新（都先锁 1 再锁 2）→ 不会死锁，第二个等待后成功，两行都 +20 |
| `oppositeOrderDeadlock` | 相反顺序（A: 1→2，B: 2→1）→ 触发 InnoDB 死锁，一方被回滚（错误码 1213） |
| `lockWaitTimeout1205` | A 持有行锁不提交，B 设置 `innodb_lock_wait_timeout=1` → 等待约 1 秒后报 1205 |
| `uniqueConflictWaitsThenSucceeds` | A 插入主键 99 未提交，B 插入同主键 → 阻塞等待；A 回滚后 B 成功写入 |
| `deadlockLogged` | 死锁后 `SHOW ENGINE INNODB STATUS` 含 `LATEST DETECTED DEADLOCK` |

## 运行

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e17-e18-mysql.ps1
```

## 结论

- InnoDB 的死锁检测是**等待图检测**：相反加锁顺序必然成环，检测后主动回滚代价较小的事务（返回 1213）；
- 固定加锁顺序（如按主键排序更新）可以避免绝大多数死锁；
- 锁等待超时（1205）由 `innodb_lock_wait_timeout` 控制，与死锁不同——等待方自己超时返回；
- 唯一键冲突的等待不是死锁：前一个事务回滚后插入即可成功；生产上应把 1213/1205 视为可重试错误并配合幂等重试。

## 边界

- 未测间隙锁/临键锁的具体锁范围（`mvcc-next-key-lock.md` 理论覆盖）；
- 未测高并发下的死锁频率与重试退避策略效果。

实际输出见 [verification.md](verification.md)。
