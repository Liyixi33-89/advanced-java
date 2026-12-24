# E23 · Redis 主从切换丢锁（E20 未覆盖的真实缺陷）

> 状态：**PASS**（真实 Redis 3.0.504 主从两进程 6390/6391；个人能力待评审）。

## 目标

E20 验证了「单机 Redis 锁 + fencing」的正确性，但**没有覆盖异步复制丢锁**。本实验复现：

| 断言 | 行为 |
|---|---|
| `replicationUp` | 主（6390）+ 从（6391）复制建立（`connected_slaves:1`、`master_link_status:up`） |
| `lockReplicated` | 正常情况：锁写入主后会复制到从（证明复制链路本来通） |
| `lostLockOnFailover` | **核心**：断开复制（模拟主在同步前宕机）→ A 在旧主拿锁 → 从提升新主（没有这把锁）→ B 在新主拿同一把锁成功 → **A、B 双持** |
| `dualWrite` | 双持后果：没有 fencing 时，B 与新主上的旧持有者 A 都写入同一资源 → 后写覆盖前写（`value-A-stale`） |
| `fencing` | 修复：资源侧单调 fencing token 拒绝旧持有者（`writeA=false`，`value-B`） |

## 运行方式

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e23-redis-failover-lock.ps1
```

脚本自启主(6390)+从(6391) 两个 redis-server 进程（数据目录 `.session_tmps/redis-failover`），运行后清理；依赖本机 `C:\Program Files\Redis\redis-server.exe` 与 m2 的 Jedis 3.8.0。

## 结论

- **Redis 主从是异步复制**：锁写入主后在「复制到从」之前主宕机 → 从提升后没有这把锁 → 新客户端可以再次拿到同一把锁 → **双持**。
- 这是 Redis 分布式锁的经典缺陷（Martin Kleppmann 对 Redlock 的质疑正是基于此）：
  - 单机/主从的 Redis 锁**不能保证互斥安全**；
  - 客户端「自觉」检查锁是否仍持有是不够的——A 不知道锁已经丢了。
- **修复**：受保护资源侧必须校验单调递增的 **fencing token**（由发号方保证单调，不因主从切换回退）；关键数据正确性用 DB 唯一约束/条件更新（交易库存即如此）。
- 更彻底的方案：共识存储（etcd/ZooKeeper）的租约 + fencing，或 Redlock（仍受时钟/主从质疑，需评估）。

## 边界

- 用 `SLAVEOF NO ONE` 手动提升从节点，**不是** Sentinel 自动故障转移；无 Sentinel 环境。
- 单机两进程模拟主从，不是真实网络分区。
- 未验证 Redis Cluster、Redlock、以及「新主发号不复用旧 token」的实现细节（本实验显式用 tokenA=1/tokenB=2 模拟）。
- 结果只证明缺陷可复现，不代表生产可用性。

实际输出见 [verification.md](verification.md)。
