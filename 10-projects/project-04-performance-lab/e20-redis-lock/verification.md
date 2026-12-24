# 验证报告：E20 · Redis 分布式锁的正确性边界

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-24 |
| 状态 | PASS（资产；个人待评审） |
| 环境 | Windows 11 / amd64；Temurin OpenJDK 21.0.12.1；Redis 3.0.504（本机 6379）；Jedis 3.8.0 |
| 命令 | `powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e20-redis-lock.ps1` |
| 入口 | `lab.lock.RedisLockLab` |

## 断言结果（原始输出）

```text
ASSERT mutex OK winners=1 owner=owner-B
ASSERT unlockValueCheck OK aGot=true bGot=true deleted=0 owner=owner-B
ASSERT fencing OK tokenA=1 tokenB=2 writeA=false writeB=true value=value-B
ASSERT noFencing OK value=value-A-stale
ASSERT renew OK renewed=1 ttl=1499 aliveAfterOldExpiry=true otherBlocked=false
RESULT PASS E20
E20 exit=0
```

## 结论

- `SET NX PX` 互斥：并发抢锁仅 1 个成功；
- Lua 比对 value 后解锁：A 的延迟解锁 `deleted=0`，未误删 B 的锁；
- 资源侧 fencing：token 2 写入成功、token 1 被拒；
- 无 fencing 对照组：旧持有者 A 的写入覆盖了 B（`value-A-stale`）；
- 续期：`PEXPIRE` 后 ttl=1499ms，原 400ms TTL 过后仍持有，其它客户端无法获取（`otherBlocked=false`）。

## 局限

单机 Redis；未验证主从切换丢锁/双持、Redlock、高并发性能。
