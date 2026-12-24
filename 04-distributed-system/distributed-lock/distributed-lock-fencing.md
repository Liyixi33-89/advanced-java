---
topic-id: distributed-lock-fencing
stage: L-P3
status: experimentally-verified
target-level: L4
evidence: theory + experiment（E11 + E20 真实 Redis 锁 + E23 主从丢锁）
env: 概念与单 JVM 模型（E11）；真实 Redis 6379 + Jedis 3.8.0（E20）；Redis 3.0.504 主从 6390/6391（E23）
prerequisites:

  - ../README.md
  - ../idempotency/README.md
updated: 2026-12-21
---

# 分布式锁与 Fencing Token：正确性边界

## 学习目标

能说明分布式锁（Redis/ZooKeeper/etcd）的典型失效场景（过期、误释放、主从切换、GC 停顿），能解释 Fencing Token 为什么必须在受保护资源侧校验，能判断哪些业务不应只靠锁。

## 前置检查

1. `SET key value NX PX` 加锁后，解锁为什么必须校验 value（Lua）？
2. Redis 主从切换时锁会有什么问题？
3. 锁自动过期但持有者仍在执行会怎样？
4. Fencing Token 由谁校验？为什么？
5. 库存/余额扣减为什么不建议只靠分布式锁保证正确性？

## 原理与架构

- 分布式锁提供“互斥”但不是“强一致”：网络延迟、租约过期、时钟漂移、GC 停顿都会导致两个持有者短暂同时认为自己持锁。
- Redis 锁：`SET NX PX` + 唯一 value + Lua 删除；主从异步复制下主挂可能丢锁。
- ZooKeeper/etcd：临时节点/租约，基于共识更可靠，但仍有租约过期问题。
- **Fencing Token**：每次获得锁/租约时获得单调递增 token（如 etcd revision），受保护资源（DB）只接受更大 token，拒绝旧持有者写入。关键是**存储侧**校验，而不是客户端自觉。
- 正确性兜底：数据库唯一约束、条件更新、版本号（乐观锁）、状态机；锁只用于减少竞争/重复计算。

## 源码定位

本轮未核对 Redis/ZK/etcd 源码；E11 的 FencedStore 是单 JVM CAS 模型，不是共识实现。

## 最小实现

[E11 distributed-faults](../../10-projects/project-04-performance-lab/e11-distributed-faults/README.md) 中 `fencingRejectsOldLeader`：旧 token=5 的写入被已见 token=10 存储拒绝；`newWrite=true, oldWrite=false`。见 [verification](../../10-projects/project-04-performance-lab/e11-distributed-faults/verification.md)。

## 业务场景

- 适用：调度 Leader 防脑裂、任务分片分配、防止重复定时任务。
- 不适用：库存/余额正确性唯一手段（必须 DB 条件更新/约束兜底）。
- 规模：锁竞争热点、租约续期与网络分区。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 锁过期仍在执行 | 双执行 | 租约续期 + 业务幂等 + fencing |
| 解锁不校验 value | 误删他人锁 | Lua 校验 value |
| Redis 主从切换 | 丢锁 | 关键资源 DB 侧约束 / 更强一致性存储 |
| GC 停顿超过租约 | 旧持有者恢复后写入 | 存储侧拒绝旧 token |
| 锁超时太短 | 频繁失效 | 按业务时长评估 |

## 性能

锁增加网络往返；过度使用锁降低吞吐；无实测。

## 方案权衡

| 方案 | 互斥可靠性 | 性能 | 复杂度 | 适用 |
|---|---|---|---|---|
| Redis 锁 | 中（主从风险） | 高 | 低 | 防重复计算 |
| ZK/etcd 租约 | 高 | 中 | 中 | 选主/协调 |
| DB 唯一约束/条件更新 | 高 | 中 | 低 | 关键数据正确性 |
| Fencing + DB | 高 | 中 | 中 | 防旧持有者写入 |

## 项目映射

- [调度项目](../../10-projects/project-02-distributed-scheduler/README.md) 是选举/租约/fencing 的唯一实现载体。
- [交易项目](../../10-projects/project-01-trading-platform/README.md) 库存用 DB 条件更新，不以锁替代正确性。

## 验收

- 资产：E11 单 JVM fencing 模型已 PASS；**E20 真实 Redis 锁正确性已 PASS**；真实分区与共识未做。
- 个人：能解释“为什么客户端自觉不够”，并在 DB 层设计 token 校验 SQL。

## 演进与复盘

E20 已在真实 Redis（6379，Jedis 3.8.0）验证：`SET NX PX` 互斥（并发仅 1 个成功）；Lua 比对 value 后解锁（旧持有者延迟解锁 `deleted=0`，不误删他人锁）；锁过期 + 新持有者接管后，资源侧 fencing 拒绝旧 token 写入（`writeA=false`）；**对照组**：无 fencing 时旧写入成功覆盖新值；续期 `PEXPIRE` 延长持有且他人拿不到。证据见 [E20](../../10-projects/project-04-performance-lab/e20-redis-lock/verification.md)。

E23 进一步在真实 Redis 3.0.504 主从（6390/6391）上复现了**异步复制丢锁**：锁写入旧主后断开复制（模拟同步前主宕机）→ 从节点提升为新主（没有这把锁）→ 新客户端再次拿到同一把锁 → **A、B 双持**；无 fencing 时旧持有者写入覆盖新值；加资源侧 fencing token 后旧持有者写入被拒。证据见 [E23](../../10-projects/project-04-performance-lab/e23-redis-failover-lock/verification.md)。

**结论**：Redis 主从锁不保证互斥安全（经典缺陷），关键资源正确性必须落到存储侧约束/条件更新或共识存储的租约 + fencing。

遗留：用 `SLAVEOF NO ONE` 手动提升而非 Sentinel 自动故障转移；未做 Redlock；未测高并发锁性能。
