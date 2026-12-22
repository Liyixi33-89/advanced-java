---
topic-id: redis-overview
stage: L-P2
status: draft
target-level: L4
evidence: theory + experiment
env: Redis 3.0.504（本机，E09 仅验证基础命令与 TTL）；未做集群/内存/热 key 实验
prerequisites:
  - ../README.md
  - ../../00-governance/version-policy.md
  - cache-consistency/cache-penetration-consistency.md
updated: 2026-12-22
---

# Redis 总览：单线程模型、数据结构与治理边界

> 本篇是 redis 子域的导航型正文，说明单线程执行模型与各子主题的关系；不替代子主题正文（缓存一致性、热点 Key、内存治理、Cluster 架构）。

## 学习目标

能说清 Redis 单线程执行模型（命令原子性、为什么快、阻塞风险），能按问题类型定位子主题（缓存穿透/一致性、热点 Key、内存治理、Cluster），并知道各子主题的边界与常见误区。

## 前置检查

1. Redis 为什么是单线程还很快？（内存 + IO 多路复用 + 无锁）
2. 单线程模型下哪些操作会阻塞？（KEYS、大 key 删除、复杂 Lua）
3. 缓存穿透/击穿/雪崩分别怎么解？
4. 内存会无限涨吗？`maxmemory-policy` 有哪些？
5. 单机 Redis 什么时候需要 Cluster？

## 原理与架构

- **执行模型**：单线程处理命令（Redis 6+ 网络 IO 可多线程，命令执行仍单线程）→ 命令天然原子；慢命令阻塞所有请求。
- **数据结构**：String/List/Hash/Set/ZSet 等，底层编码（ziplist/listpack、hashtable、skiplist）随数据量转换；不同结构影响内存与复杂度。
- **持久化**：RDB（快照，fork COW）与 AOF（追加日志，重写）；影响重启恢复与内存占用。
- **缓存模式**：Cache Aside（读缓存→回源→写缓存；写 DB 后删缓存）；过期删除是惰性 + 定期，不即时释放内存。
- **四类子主题**：
  - [缓存穿透/击穿/雪崩与一致性](cache-consistency/cache-penetration-consistency.md)（E09：`SET/DECR/GET`、空值 TTL 验证）；
  - [热点 Key 治理](hotkey-governance/redis-hotkey-governance.md)：本地缓存/多副本/限流；
  - [内存治理](memory-governance/redis-memory-governance.md)：淘汰策略/大 Key/无 TTL；
  - [Cluster 架构](cluster-architecture/redis-cluster-architecture.md)：16384 槽位/MOVED/ASK/故障转移。

```mermaid
flowchart LR
  C[Client] --> R[Redis 单线程执行]
  R --> D[数据结构/内存]
  R --> P[持久化 RDB/AOF]
  R -.问题分类.-> S[一致性/热 key/内存/Cluster]
```

## 源码定位

未核对 Redis 源码；以官方文档与本机实验为准（本机 Redis 3.0.504 版本较旧，部分特性如 `UNLINK`/LFU 需更高版本验证）。

## 最小实现

- E09（本机 Redis 3.0.504）：`SET`/`DECR`/`GET` 后库存为 99（单命令原子）；写入空值标记并设置 TTL；热点 key TTL 过期时间返回 1～2。见 [E09 验证](../../10-projects/project-04-performance-lab/e09-redis-cache/verification.md)。
- 交易项目当前未使用 Redis（T-P2 用 `consumed_event` 唯一键做幂等）；配置项目 C-P1 规划用 Redis Pub/Sub 广播配置变更（未实现）。

## 业务场景

- 适用：缓存读多写少数据、分布式锁（需 fencing，见 04）、计数器、会话、Pub/Sub。
- 不适用：强一致库存扣减仅靠缓存；大 value 存储（应对象存储）。
- 规模：单机内存/QPS 上限 → 主从（Sentinel）或 Cluster。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 慢命令（KEYS/大 key） | 全实例阻塞 | 禁用/UNLINK/拆分 |
| 缓存穿透 | DB 被打满 | 空值/布隆过滤器 |
| 缓存击穿/雪崩 | 回源雪崩 | 互斥重建/逻辑过期/TTL 抖动 |
| 删除缓存失败 | 读到旧值 | 重试/延迟双删/TTL |
| 无 maxmemory/TTL | OOM/内存涨 | maxmemory + 策略 + TTL 规范 |
| 单机容量到顶 | 无法扩容 | Cluster/分片 |

## 性能

E09 只验证命令语义与 TTL 行为，不是压测；未实测 QPS/命中率/延迟。

## 方案权衡

| 方案 | 收益 | 代价 | 适用 |
|---|---|---|---|
| 本地缓存（Caffeine） | 纳秒级、无网络 | 多实例不一致 | 极热/极少变更 |
| 单机 Redis | 简单、毫秒级 | 单点/容量上限 | 小规模 |
| 主从 + Sentinel | 读扩展/自动切换 | 复制延迟 | 中等规模 |
| Redis Cluster | 分片扩展 | 复杂度/跨槽限制 | 大规模 |

## 项目映射

- [交易项目](../../10-projects/project-01-trading-platform/README.md)：当前未用缓存；如引入需治理 TTL/大 key/一致性。
- [配置项目](../../10-projects/project-03-config-governance/ARCH.md)：C-P1 用 Redis Pub/Sub（单机）。

## 验收

- 资产：draft + E09 命令语义验证。
- 个人：能按问题类型说清四类子主题的解法与取舍。

## 演进与复盘

遗留：未做并发穿透/击穿压测、热 key、内存/淘汰、Cluster 实验；本机 Redis 版本较旧，部分特性需升级后验证。
