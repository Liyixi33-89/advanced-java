---
topic-id: cache-optimization-design
stage: L-P4
status: draft
target-level: L4
evidence: theory
env: 概念专题；E09 仅验证 Redis 基础命令语义
prerequisites:
  - ../README.md
  - ../../03-database-architecture/redis/cache-consistency/cache-penetration-consistency.md
updated: 2026-12-22
---

# 缓存优化：多级缓存、命中率与一致性

## 学习目标

能评估缓存收益与代价（命中率、延迟、内存、一致性），能为读多写少场景设计本地+分布式多级缓存与失效策略，能识别缓存反而拖慢系统的场景。

## 前置检查

1. 缓存命中率 90% 与 99% 的 DB 回源压力差别多大？
2. 本地缓存（Caffeine）与 Redis 各自适合什么数据？
3. 缓存更新是写穿（write-through）、写回（write-behind）还是失效（invalidate）？
4. 缓存大 key/热 key 会造成什么问题？
5. 什么时候「加缓存」反而是错的？

## 原理与架构

- **收益**：读多写少、热点集中数据；命中率提升直接降低 DB QPS。命中率 90% 时回源 10%，99% 时回源 1%（相同总 QPS 下回源差 10 倍）。
- **多级缓存**：L1 本地（Caffeine/Guava，纳秒级，容量小、多实例不一致）→ L2 Redis（毫秒级，共享）→ DB；需处理 L1 失效广播（Pub/Sub）或短 TTL。
- **写入策略**：
  - Cache Aside（更新 DB 后删缓存）：通用，但存在并发旧值窗口；
  - Write Through：写缓存同时写 DB，一致性好但写延迟高；
  - Write Behind：异步批量写 DB，性能高但丢数据风险。
- **失效**：TTL、主动删除、Pub/Sub 广播；需防雪崩（TTL 抖动）与穿透（空值/布隆）。
- **大 key / 热 key**：大 key 阻塞单线程与网络；热 key 打满单分片；需拆分/本地缓存/副本。
- **反模式**：写多读少、命中率极低、强一致资金数据、缓存与 DB 双写不一致导致脏数据。

```mermaid
flowchart LR
  R[请求] --> L1[本地缓存 Caffeine]
  L1 -->|miss| L2[Redis]
  L2 -->|miss| DB[(DB)]
  DB --> L2
  L2 --> L1
```

## 源码定位

概念专题；E09 仅验证 Redis 命令与 TTL 行为，未核对 Caffeine/Redis 内部源码。

## 最小实现

- E09 验证 Redis 单命令原子/TTL（见 [E09 验证](../../10-projects/project-04-performance-lab/e09-redis-cache/verification.md)）。
- 未实现多级缓存；未做命中率压测。

## 业务场景

- 适用：商品详情、配置读取、热点用户信息、榜单。
- 不适用：库存扣减等强一致写路径（不能仅靠缓存）、极低命中率数据。
- 规模：缓存内存与 DB 容量决定缓存比例；需监控命中率与回源 QPS。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 缓存穿透 | DB 被打满 | 空值/布隆过滤器 |
| 缓存击穿 | 热点回源雪崩 | 互斥重建/逻辑过期 |
| 缓存雪崩 | 大量 key 同时过期 | TTL 抖动、多级、降级 |
| 大 key | 单线程阻塞/网络打满 | 拆分/异步删除 |
| 热 key | 单分片热点 | 本地缓存/多副本 |
| L1 不一致 | 多实例读到旧值 | Pub/Sub 失效/短 TTL |

## 性能

E09 只证明命令语义，不等于压测；未实测命中率/QPS/延迟。缓存收益需用真实流量评估，不能凭空写提升倍数。

## 方案权衡

| 方案 | 一致性 | 延迟 | 复杂度 | 适用 |
|---|---|---|---|---|
| 本地缓存 | 弱（多实例） | 最低 | 低 | 极少变更配置/字典 |
| Redis 单级 | 最终一致 | 毫秒 | 中 | 通用读缓存 |
| 多级缓存 | 弱→中 | 最低 | 高（失效广播） | 高 QPS 热点 |
| 不缓存 | 强（读 DB） | DB 延迟 | 低 | 写多读少/强一致 |

## 项目映射

- [交易项目](../../10-projects/project-01-trading-platform/README.md)：商品/库存读可考虑缓存（当前未实现）。
- [配置项目](../../10-projects/project-03-config-governance/README.md)：客户端本地缓存 + 长轮询（C-P1 规划）。

## 验收

- 资产：draft（理论）+ E09 命令验证。
- 个人：能为读多写少场景画出多级缓存与失效方案，并说明命中率与一致性代价。

## 演进与复盘

遗留：未做本地缓存/多级缓存实现与压测；未做热 key/大 key 实验。
