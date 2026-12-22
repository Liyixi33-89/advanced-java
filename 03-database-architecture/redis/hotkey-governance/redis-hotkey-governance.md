---
topic-id: redis-hotkey-governance
stage: L-P2
status: draft
target-level: L4
evidence: theory
env: 概念专题；本机 Redis 3.0.504（E09 仅验证基础命令）；未做热 key 实验
prerequisites:
  - ../README.md
  - ../cache-consistency/cache-penetration-consistency.md
  - ../../../01-roadmap/phase-plan.md
updated: 2026-12-22
---

# Redis 热点 Key 治理

## 学习目标

能识别热点 Key 的成因与影响（单分片/单线程瓶颈、缓存击穿、大流量回源），能设计热点发现、分散（本地缓存/多副本）、限流与降级方案，并能说明为何热 key 治理在 Cluster 与单机上策略不同。

## 前置检查

1. Redis 单线程模型下热 key 会卡住什么？
2. Redis Cluster 中一个 key 只在一个 slot/分片上，热 key 导致什么问题？
3. 如何发现热点 key？（业务埋点、proxy 统计、hotkeys 参数、采样）
4. 热点 key 的常见治理手段有哪些？
5. 热 key + 过期（击穿）叠加时风险是什么？

## 原理与架构

- **成因**：秒杀商品、明星/爆款、配置全局 key、高频计数 key。
- **影响**：单分片 QPS 打满、网络带宽打满、单线程阻塞拖慢其他请求；集群下无法靠加节点分摊同一个 key。
- **发现**：
  - 客户端埋点/采样统计 key 访问量；
  - 代理层（如 Twemproxy/Codis/自研 proxy）统计；
  - Redis `redis-cli --hotkeys`（需要 LFU 淘汰策略）或 `MONITOR`（慎用，开销大）。
- **治理**：
  - 本地缓存（L1）+ 短 TTL 挡住绝大部分读；
  - 多副本 key（key 加随机后缀拆成 N 份，读时随机选一份）；
  - 读写分离/多从库读；
  - 限流/降级（热 key 不可用时返回兜底）；
  - 分片打散（如果业务允许）。
- **击穿叠加**：热 key 过期瞬间回源；用互斥重建或逻辑过期。

```mermaid
flowchart LR
  R[请求] --> L[本地缓存 L1]
  L -->|miss| P{热点探测}
  P -->|热| LC[限流/降级]
  P -->|普通| RD[Redis 读]
  RD --> DB[(DB 回源)]
```

## 源码定位

概念专题；未核对 Redis 源码。

## 最小实现

- E09 仅验证 Redis 基础命令/TTL 语义（见 [E09 验证](../../../10-projects/project-04-performance-lab/e09-redis-cache/verification.md)），未做热 key 压测。

## 业务场景

- 适用：爆款商品详情、秒杀库存展示、全局配置、排行榜。
- 不适用：访问均匀、无热点特征的普通 key；强一致写路径（热 key 分摊需谨慎）。
- 规模：热 key 的 QPS 决定需要多少本地缓存/副本。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 热 key 打满单分片 | 集群其他请求也变慢 | 本地缓存/多副本/限流 |
| 热 key 过期 | 回源雪崩 | 逻辑过期/互斥重建 |
| 热 key 删除/大 key 删除 | 阻塞主线程 | 异步删除（UNLINK） |
| 热点探测本身开销大 | 影响性能 | 采样而非全量 |
| 多副本读不一致 | 数据短暂不一致 | 短 TTL/最终一致 |

## 性能

未实测。热 key 会导致单实例 CPU/网络饱和，即使集群总容量足够也无法分摊；需客户端本地缓存解决。

## 方案权衡

| 方案 | 收益 | 代价 | 适用 |
|---|---|---|---|
| 本地缓存 | 挡住绝大多数读 | 多实例不一致 | 读多写少热 key |
| 多副本 key | 分散到多分片 | 写需更新多份 | 可拆的 key |
| 读写分离 | 分摊读 | 复制延迟 | 读多 |
| 限流降级 | 保护系统 | 功能受损 | 极端峰值兜底 |

## 项目映射

- [交易项目](../../../10-projects/project-01-trading-platform/README.md)：商品/库存展示可涉及热 key（当前未用缓存）。
- [配置项目](../../../10-projects/project-03-config-governance/README.md)：全局配置 key 易成热点，客户端本地缓存可缓解（C-P1 规划）。

## 验收

- 资产：draft（理论）。
- 个人：能给出热 key 发现方式与至少两种治理方案，并说明集群下的局限。

## 演进与复盘

遗留：未做热 key 发现与多副本/本地缓存实验；未评估热点探测开销。
