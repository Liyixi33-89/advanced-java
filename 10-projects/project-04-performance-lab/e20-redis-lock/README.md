# E20 · Redis 分布式锁的正确性边界

> 状态：**PASS**（真实 Redis 6379 + Jedis 3.8.0；个人能力待评审）。

## 目标

验证「Redis 分布式锁 + fencing token」的正确性边界，并证明「锁本身 ≠ 安全」：

| 断言 | 行为 |
|---|---|
| `mutex` | 两客户端并发 `SET NX PX` 只有一个成功（互斥） |
| `unlockValueCheck` | A 的锁过期、B 拿到锁后，A 的延迟解锁（Lua 比对 value）被拒（`deleted=0`），B 的锁未删 |
| `fencing` | A（token=1）锁过期、B（token=2）接管后，资源侧 fencing 校验拒绝 A 的写入（`writeA=false`） |
| `noFencing` | **对照组**：没有 fencing 时 A 的旧写入成功覆盖 B（`value=value-A-stale`）——证明只靠锁不安全 |
| `renew` | 续期（Lua 比对 value + `PEXPIRE`）延长持有；原 TTL 过后仍持有，其它客户端拿不到 |

## 运行方式

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e20-redis-lock.ps1
```

依赖本机 Redis 6379 与 `~/.m2` 的 Jedis 3.8.0、commons-pool2、slf4j/logback；不可达时 `BLOCKED` 退出 2。

## 结论

- **加锁**用 `SET key value NX PX`（原子设置过期），**解锁与续期**必须用 Lua 比对 value——否则锁过期后旧持有者会误删/误续他人的锁；
- **锁过期后旧持有者仍在执行**是真实风险（GC 停顿、慢查询、网络延迟）；资源侧必须校验单调递增的 fencing token，拒绝旧持有者写入；
- 对照组明确显示：没有 fencing 时，锁过期后的旧写入会成功覆盖新持有者——「锁只保证互斥时间窗，不保证过期后的正确性」。

## 边界

- 单机 Redis，**未**验证主从切换丢锁 / 主从异步复制导致的双持（Redis 锁的经典缺陷）。
- 未验证 Redlock 算法、未做高并发性能压测。
- 结果只证明机制在本机可复现，不代表生产可用性。
- 实际输出见 [verification.md](verification.md)。
