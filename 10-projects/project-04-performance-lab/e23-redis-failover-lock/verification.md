# 验证报告：E23 · Redis 主从切换丢锁

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-24 |
| 状态 | PASS（资产；个人待评审） |
| 环境 | Windows 11 / amd64；Temurin OpenJDK 21.0.12.1；Redis 3.0.504（主 6390 + 从 6391，两进程）；Jedis 3.8.0 |
| 命令 | `powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e23-redis-failover-lock.ps1` |
| 入口 | `lab.failover.RedisFailoverLockLab` |

## 断言结果（原始输出）

```text
ASSERT replicationUp OK master=connected_slaves:1 replica=link:up
ASSERT lockReplicated OK replicaValue=owner-warmup
ASSERT lostLockOnFailover OK aHolds=true newMasterHadLock=null bHolds=true newMasterOwner=owner-B
ASSERT dualWrite OK afterB=value-B afterStaleA=value-A-stale
ASSERT fencing OK writeA=false writeB=true value=value-B
RESULT PASS E23
E23 exit=0
```

## 结论

- 主从复制正常建立（`connected_slaves:1` / `master_link_status:up`），锁写入主后会复制到从；
- 断开复制后 A 在旧主拿锁、从提升为新主时该锁不存在；B 在新主上拿同一把锁成功 → **A、B 双持**；
- 双持且无 fencing 时，旧持有者 A 的写入覆盖 B（`value-A-stale`）；
- 资源侧 fencing token 拒绝旧持有者（`writeA=false`，最终 `value-B`）。

## 过程中修复的问题

1. 初始化时对从节点执行 `DEL` 报 `READONLY You can't write against a read only slave` → 只清主节点（清理命令会复制到从）；
2. 从节点提升为新主后再清理测试残留，旧主（已失去从）单独清。

## 局限

用 `SLAVEOF NO ONE` 手动提升，不是 Sentinel 自动故障转移；单机两进程；未验证 Redlock/Cluster/新主发号不回退。
