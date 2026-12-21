---
topic-id: cache-penetration-consistency
stage: L-P2
status: experimentally-verified
target-level: L4
evidence: theory + experiment
env: Redis 3.0.504（本机）；实验 E09；未做 Cluster/并发压测
prerequisites:

  - ../../README.md
  - ../../../01-roadmap/phase-plan.md
updated: 2026-12-21
---

# 缓存穿透、击穿、雪崩与一致性边界

## 学习目标

能区分穿透/击穿/雪崩并给出对应方案（空值缓存/布隆过滤器、互斥重建/逻辑过期、TTL 抖动），能说明缓存一致性常用策略的窗口与代价。

## 前置检查

1. 缓存穿透与缓存击穿的区别？
2. 缓存雪崩的常见成因？
3. 先删缓存后更新 DB 与先更新 DB 后删缓存，各自有什么窗口？
4. 延迟双删解决什么问题？还有哪些兜底？
5. 本地缓存多实例如何保持一致？

## 原理与架构

- **穿透**：查询不存在的数据，缓存不命中每次打 DB；方案：缓存空值（短 TTL）+ 布隆过滤器。
- **击穿**：热点 key 过期瞬间大量请求回源；方案：互斥重建（SETNX 锁）或逻辑过期（不设 TTL，异步刷新）。
- **雪崩**：大量 key 同时过期或 Redis 故障；方案：TTL 随机抖动、多级缓存、降级。
- **一致性**：
  - 先更 DB 后删缓存（Cache Aside）：仍有删除失败/并发读旧值窗口；可重试 + 延迟双删 + TTL 兜底；
  - 订阅 binlog 异步删缓存：最终一致，复杂度高；
  - 本地缓存多实例：Pub/Sub 广播失效或短 TTL。

## 源码定位

本轮未核对 Redis 源码；以 Redis 官方文档和实验为准。

## 最小实现

E09：[e09-redis-cache](../../../10-projects/project-04-performance-lab/e09-redis-cache/README.md)（本机 Redis 3.0.504）验证了：

- `SET`/`DECR`/`GET` 后库存为 99（单命令原子）；
- 写入空值标记并设置 TTL；
- 热点 key TTL 过期时间返回 1～2。
实际输出见 [verification](../../../10-projects/project-04-performance-lab/e09-redis-cache/verification.md)。
**未做**并发穿透/击穿压测和 DB 一致性实验。

## 业务场景

- 适用：商品详情、配置缓存、热点数据读多写少。
- 不适用：强一致库存扣减仅靠缓存（需 Redis 原子脚本/DB 条件更新）。
- 规模：热点 key 需本地缓存/分片；大 key 需拆分。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 大量不存在 key | DB 被打满 | 空值缓存/布隆过滤器 |
| 热点 key 过期 | 回源雪崩 | 逻辑过期/互斥重建 |
| 删除缓存失败 | 读到旧值 | 重试/延迟双删/TTL |
| 缓存与 DB 双写不一致 | 脏数据 | 以 DB 为准，重试删除 |
| Redis 宕机 | 全量回源 | 本地缓存/降级/限流 |

## 性能

未做压测，不写命中率/QPS。E09 只证明命令语义与 TTL 行为。

## 方案权衡

| 方案 | 一致性 | 复杂度 | 适用 |
|---|---|---|---|
| Cache Aside | 最终一致 | 低 | 通用 |
| 延迟双删 | 减少不一致窗口 | 中 | 读多写少 |
| binlog 订阅 | 最终一致 | 高 | 多实例/严场景 |
| 逻辑过期 | 防击穿 | 中 | 热点 key |

## 项目映射

- [交易项目](../../../10-projects/project-01-trading-platform/README.md) 商品详情多级缓存 + 改价失效；秒杀库存用 Redis Lua 原子预扣（需另做实验）。
- E09 为实验入口。

## 验收

- 资产：E09 已 PASS，见 verification.md。
- 个人：能针对穿透/击穿/雪崩各给方案并说明一致性窗口。

## 演进与复盘

遗留：并发穿透/击穿实验、缓存与 DB 一致性实验、Redis Cluster 故障转移未做。
