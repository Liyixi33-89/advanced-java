---
adr: ADR-009
status: accepted
date: 2026-12-22
decided: 2026-12-22
deciders: learning-maintainer
scope: project-01-trading-platform T-P3 限流
---

# ADR-009 · 限流实现：本地令牌桶 + Redis 集中式

## 上下文

交易项目 T-P3 已实现单实例内存令牌桶（`RateLimiter`）。多实例部署时每实例各自计数，总配额 = 实例数 × 阈值，无法全局精确限流。

## 约束与目标

- 单实例默认行为不变（离线测试不依赖 Redis）。
- 多实例可共享配额（集中式）。
- 限流组件自身故障不能拖垮下单（需降级）。

## 候选方案

| 方案 | 收益 | 代价 | 风险 |
|---|---|---|---|
| 本地令牌桶（已有） | 无依赖、纳秒级 | 多实例配额不准 | 配额超发 |
| Redis 固定窗口计数 + Lua（本决策） | 多实例共享配额、原子 | 依赖 Redis、每次一次网络往返 | Redis 故障 |
| Redis 滑动窗口/ZSet | 更平滑 | 内存/复杂度高 | 同左 |
| 网关统一限流 | 入口集中 | 只覆盖入口 | 需网关 |

## 决策

保留本地令牌桶作为默认与降级实现；新增 **Redis + Lua 固定窗口计数限流**（`RedisRateLimiter`），通过 `trading.rate-limit.redis-enabled=true` 启用，`OrderGuard.check` 优先走 Redis，Redis 不可达自动降级本地令牌桶。

- 键：`rl:{name}:{epochSecond}`，`INCR` 首次设 `EXPIRE 2`，超过阈值返回 0；
- 不引入 Spring Data Redis，使用本地 m2 已有的 `jedis 3.8.0`（+ `commons-pool2 2.12.1`）。

## 优势/代价

优势：多实例共享配额、原子计数、故障自动降级。代价：每请求一次 Redis 往返；固定窗口存在边界突刺（窗口内前 1ms 与后 1ms 可双倍放行）。

## 追加：滑动窗口（2026-12-22）

为消除固定窗口边界突刺，`RedisRateLimiter` 增加 `redis-mode=sliding`：ZSet 滑动窗口 Lua 脚本（`ZREMRANGEBYSCORE 0 now-windowMs` 清理过期成员 → `ZCARD >= permits` 拒绝 → `ZADD now member` → `PEXPIRE`）。键 `rl:sw:{name}`。

实测对比（本机 Redis 3.0.504，每窗口 permits=3）：

- 固定窗口：跨秒边界两批合计 > 3（双倍放行）；
- 滑动窗口：跨秒边界任意 1 秒内总放行恰为 3；窗口过后恢复放行。

## 风险与回退

风险：Redis 故障 → 降级到本地令牌桶（已测）；窗口边界突刺未测。
回退：`trading.rate-limit.redis-enabled=false` 即回到本地令牌桶。

## 验证

本机 Redis 3.0.504（127.0.0.1:6379）：

- `TradingMqAndLimitTest.redisRateLimiterSharesQuotaAndFallsBackWhenDisabled`：同一秒 3 次放行、第 4 次拒绝；第二个 `RedisRateLimiter` 实例共享配额被拒。
- `TradingMqAndLimitTest.redisRateLimiterFallsBackToLocalWhenRedisUnavailable`：指向不可达端口时降级本地令牌桶并生效。
- `TradingMqAndLimitTest.orderGuardUsesRedisQuotaWhenEnabled`：`OrderGuard` 走 Redis 配额 2/s，5 次调用放行 ≤2。

## 状态

accepted（2026-12-22，真实 Redis 3.0.504 验证；滑动窗口/集群限流未做）。
