---
topic-id: redis-memory-governance
stage: L-P2
status: draft
target-level: L4
evidence: theory
env: 概念专题；本机 Redis 3.0.504（E09 仅验证基础命令）；未做内存治理实验
prerequisites:
  - ../README.md
  - ../cache-consistency/cache-penetration-consistency.md
  - ../../../01-roadmap/phase-plan.md
updated: 2026-12-22
---

# Redis 内存治理：淘汰策略、过期与大 Key

## 学习目标

能读懂 Redis 内存组成（数据/碎片/副本/缓冲），能选择合适的 `maxmemory-policy` 与过期删除策略，能识别大 Key 与内存泄漏（无 TTL key）并给出治理方案，能说明持久化对内存的影响。

## 前置检查

1. Redis 的内存除了数据本身还包含什么？
2. `maxmemory-policy` 有哪些？`allkeys-lru` 与 `volatile-lru` 区别？
3. Redis 的过期删除是惰性 + 定期，为什么需要定期删除？
4. 大 Key 有哪些危害？如何发现？
5. 为什么 `KEYS *` 不能在生产使用？

## 原理与架构

- **内存组成**：键值数据、对象元数据、碎片（`mem_fragmentation_ratio`）、复制 backlog、客户端输出缓冲、AOF 重写缓冲。
- **淘汰策略**：`noeviction`（写报错）、`allkeys-lru/lfu/random`、`volatile-lru/lfu/random/ttl`；缓存放 `allkeys-lru/lfu`，带 TTL 的数据可用 `volatile-*`。
- **过期删除**：惰性（访问时检查）+ 定期（后台随机抽样删除，`hz` 控制）；过期 key 不立即释放内存。
- **大 Key**：单 key 值过大（如 string > 10KB、hash/list/set > 5000 元素）；删除/读取阻塞单线程、迁移困难、网络打满。发现用 `redis-cli --bigkeys`、`MEMORY USAGE`、离线 RDB 分析。
- **无 TTL 缓存泄漏**：写入未设过期导致内存只增不减；需统一 TTL 策略和内存告警。
- **持久化**：RDB fork 会 COW 占内存；AOF 重写同理；内存需留余量（如 30%～50%）。
- **集群**：内存按分片不均（slot 分布不均/大 key）导致部分节点先满。

```mermaid
flowchart LR
  M[内存上涨] --> C{命中上限?}
  C -->|否| K[查大 key/无 TTL]
  C -->|是| P{淘汰策略}
  P --> E[allkeys-lfu 等]
  K --> G[拆分/加 TTL/删除]
```

## 源码定位

概念专题；未核对 Redis 源码。

## 最小实现

- E09 仅验证 `SET`/`DECR`/`GET`/空值 TTL 等基础语义（见 [E09 验证](../../../10-projects/project-04-performance-lab/e09-redis-cache/verification.md)），未做内存/淘汰实验。

## 业务场景

- 适用：所有使用 Redis 做缓存的系统，尤其是内存成本敏感场景。
- 不适用：只用 Redis 做极小缓存的场景可简化，但仍应设 maxmemory。
- 规模：内存成本 = 数据量 × (1 + 碎片 + 副本余量)；估算时要留余量。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 无 maxmemory | OOM/被系统杀 | 设置 maxmemory + 策略 |
| 缓存无 TTL | 内存只增不减 | 统一 TTL |
| 大 key | 阻塞/网络打满 | 拆分、UNLINK、禁用 KEYS |
| fork COW | 内存翻倍 | 留余量/低峰重写 |
| 分片不均 | 单节点先满 | 重分片/大 key 迁移 |
| 过期 key 堆积 | 内存不降 | 监控过期数/提高 hz |

## 性能

未实测。内存碎片率、淘汰频率、大 key 操作都会影响延迟；需真实数据观察。

## 方案权衡

| 方案 | 收益 | 代价 | 适用 |
|---|---|---|---|
| allkeys-lfu | 保留热数据 | 需 LRU/LFU 跟踪 | 缓存 |
| volatile-ttl | 优先淘汰快过期 | 需 TTL | 临时数据 |
| 拆分大 key | 降低阻塞 | 业务改造成本 | 大集合 |
| 内存扩容 | 简单 | 成本 | 数据增长快 |

## 项目映射

- [交易项目](../../../10-projects/project-01-trading-platform/README.md)：当前未使用 Redis 缓存，后续如加需治理 TTL/大 key。
- [配置项目](../../../10-projects/project-03-config-governance/README.md)：配置使用 Redis Pub/Sub，需评估内存与连接数（C-P1 规划）。

## 验收

- 资产：draft（理论）。
- 个人：能给出 maxmemory/淘汰策略选择、TTL 规范与大 key 排查方法。

## 演进与复盘

遗留：未做内存/淘汰/大 key 实验；未评估持久化 COW 对内存的影响实测。
