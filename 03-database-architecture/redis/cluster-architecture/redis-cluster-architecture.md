---
topic-id: redis-cluster-architecture
stage: L-P2
status: draft
target-level: L4
evidence: theory
env: 概念专题；本机 Redis 3.0.504（E09 仅验证基础命令）；未做集群实验
prerequisites:
  - ../README.md
  - ../cache-consistency/cache-penetration-consistency.md
updated: 2026-12-22
---

# Redis Cluster 架构：分片、复制与故障转移

## 学习目标

能说明 Redis Cluster 的槽位（slot）分片、客户端路由与 MOVED/ASK 重定向、主从复制与自动故障转移、脑裂与一致性取舍，能对比哨兵（Sentinel）与 Cluster 的适用边界。

## 前置检查

1. Redis Cluster 有多少个哈希槽？key 如何映射到槽？
2. 客户端拿到 MOVED 与 ASK 重定向后分别应该怎么做？
3. 集群中主节点宕机如何故障转移？需要多少主从？
4. 集群是否保证强一致？主从异步复制会丢数据吗？
5. 什么时候用 Sentinel（主从+哨兵）而不是 Cluster？

## 原理与架构

- **分片**：16384 个 hash slot，`slot = CRC16(key) % 16384`；key 用 `{hash tag}` 可强制同槽（多 key 操作/事务需要同槽）。
- **路由**：客户端连接任意节点，节点计算槽并返回 `MOVED`（槽已迁移完成，更新本地槽表）或 `ASK`（槽正在迁移，临时重定向到目标节点）；智能客户端缓存槽映射。
- **复制与故障转移**：
  - 每个主节点配从节点（副本），异步复制；
  - 节点间 gossip 协议检测故障（`cluster-node-timeout`）；
  - 主故障时从节点经选举提升为主，其他节点更新槽映射。
- **一致性**：异步复制 → 主宕机可能丢少量写（`WAIT` 命令可等副本确认但影响性能）；网络分区期间少数派主无法服务（`cluster-require-full-coverage` 默认 yes 时整个集群不可用，需权衡）。
- **多 key 限制**：跨槽不支持 MGET/MSET/事务/Lua 多 key；需要 hash tag 或客户端拆分。
- **Cluster vs Sentinel**：
  - Sentinel：主从 + 哨兵监控自动切换，单主（不解决单机容量/QPS 上限）；
  - Cluster：分片扩展容量与写吞吐 + 自动故障转移。
- **扩容/缩容**：槽迁移（`CLUSTER SETSLOT`/迁移工具）；大 key 迁移慢。
- **运维**：节点数/主从配置、拓扑、客户端兼容（如 Lettuce/Jedis 支持）。

```mermaid
flowchart LR
  C[Client] --> N1[Node A 槽 0-5460]
  C --> N2[Node B 槽 5461-10922]
  C --> N3[Node C 槽 10923-16383]
  N1 -.MOVED/ASK.-> N2
  N1 --> R1[Replica A]
  N2 --> R2[Replica B]
  N3 --> R3[Replica C]
```

## 源码定位

概念专题；未核对 Redis 源码；本机 Redis 3.0.504 也未启用 Cluster。

## 最小实现

- 当前无集群实验；E09 仅验证单机 Redis 基础命令语义（见 [E09 验证](../../../10-projects/project-04-performance-lab/e09-redis-cache/verification.md)）。
- 配置项目 C-P1 规划用 Redis Pub/Sub 广播配置变更（单机即可，不依赖 Cluster）；见 [配置项目 ARCH](../../../10-projects/project-03-config-governance/ARCH.md)。

## 业务场景

- 适用：单机 Redis 容量/吞吐不足、需要在线扩容、数据量超过单机内存。
- 不适用：单主可满足的小系统（Sentinel 主从更简单）；强一致/跨 key 事务场景（需谨慎设计）。
- 规模：至少 3 主 3 从起步；槽迁移与客户端兼容需评估。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 跨槽多 key 操作 | 报错 CROSSSLOT | hash tag/拆分 |
| 主宕机未复制数据 | 丢少量写 | 接受（缓存）/WAIT |
| 网络分区 | 少数派不可写 | 权衡 full-coverage/可用性 |
| 哨兵 vs Cluster 选错 | 单机瓶颈或不必要复杂 | 按规模选 |
| 扩容迁移大 key | 迁移慢/阻塞 | 拆分大 key、低峰迁移 |
| 客户端不支持 Cluster | 路由失败 | 选支持 Cluster 的客户端 |

## 性能

集群提升容量与吞吐，但跨槽操作/重定向增加延迟；未实测，不写具体 QPS。

## 方案权衡

| 方案 | 容量/扩展 | 可用性 | 复杂度 | 适用 |
|---|---|---|---|---|
| 单机 Redis | 单机上限 | 低 | 最低 | 小规模/本地 |
| 主从 + Sentinel | 读扩展 | 自动切换 | 中 | 中等规模 |
| Redis Cluster | 分片扩展 | 自动故障转移 | 高 | 大规模/在线扩容 |
| 代理（Codis 等） | 分片 | 依赖代理 | 中高 | 已有代理体系 |

## 项目映射

- [交易项目](../../../10-projects/project-01-trading-platform/README.md)：当前未使用 Redis；如引入需评估单机/哨兵/集群（未实现）。
- [配置项目](../../../10-projects/project-03-config-governance/ARCH.md)：C-P1 用 Redis Pub/Sub，当前单机足够。

## 验收

- 资产：draft（理论）。
- 个人：能解释槽位/路由/故障转移/一致性边界，并说明 Cluster 与 Sentinel 的选择依据。

## 演进与复盘

遗留：未搭建 Cluster 做迁移/故障转移实验；未评估客户端槽表缓存行为。
