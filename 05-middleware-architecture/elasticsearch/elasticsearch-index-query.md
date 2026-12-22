---
topic-id: elasticsearch-index-query
stage: L-P3
status: draft
target-level: L4
evidence: theory
env: 概念专题；未安装 Elasticsearch；未做索引/查询实验
prerequisites:
  - ../README.md
  - ../../03-database-architecture/mysql/index-optimization/index-explain-deep-pagination.md
updated: 2026-12-22
---

# Elasticsearch：倒排索引、分片与查询成本

## 学习目标

能解释 ES 的倒排索引/段（segment）/doc_values 与 MySQL B+Tree 的差异，能说明分片与副本对查询性能与写入成本的影响，能判断何时用 ES（搜索/聚合/日志）而不是 MySQL LIKE，并了解近实时（refresh）与一致性边界。

## 前置检查

1. 倒排索引与 B+Tree 分别适合什么查询？
2. 为什么 ES 是「近实时」？refresh 做了什么？
3. 分片数设太多/太少分别有什么问题？
4. 深分页在 ES 中为什么代价高？（from/size vs search_after）
5. 什么时候不该引入 ES？（数据量小/强一致事务）

## 原理与架构

- **索引结构**：倒排索引（词项→文档列表）支持全文检索/复合条件；`doc_values` 列存支持排序/聚合；段（segment）不可变、后台 merge。
- **写入流程**：写内存 buffer + translog → refresh（默认 1s）生成新 segment 使其可搜索 → flush 落盘；因此「写入后立即查」可能查不到（近实时）。
- **分片与副本**：主分片决定并行度与容量上限（创建后不可改，需 reindex/split）；副本提供高可用与读扩展。
- **查询成本**：
  - 全文查询走倒排；范围/排序/聚合依赖 doc_values；
  - 深分页 `from + size` 需在每个分片取 `from+size` 再合并，代价随偏移增长 → 用 `search_after`/`scroll`；
  - 大聚合/高基数字段消耗内存（fielddata/terms 聚合）。
- **一致性**：写入是近实时，不是事务；跨文档无 ACID；主分片写入后副本复制（`wait_for_active_shards` 可等待）。
- **与 MySQL 的关系**：MySQL 是写模型/真相源，ES 常作为搜索读模型（接近 CQRS，见 [CQRS](../../06-system-architecture/cqrs/cqrs-read-write-model.md)）；同步用 binlog（Canal/Debezium）或应用双写。

```mermaid
flowchart LR
  W[写入] --> B[内存 buffer + translog]
  B -->|refresh 1s| S[新 segment 可搜索]
  S --> Q[查询: 倒排/doc_values]
  M[(MySQL 真相源)] -->|binlog/双写| W
```

## 源码定位

概念专题；未安装 ES、未核对 Lucene/ES 源码（版本待选型，遵循版本政策）。

## 最小实现

- 当前无 ES 实验；交易项目查询走 MySQL 索引（E08 验证了 B+Tree 索引效果），未引入 ES。
- 相关读模型设计见 [CQRS](../../06-system-architecture/cqrs/cqrs-read-write-model.md)；同步思路见 [数据迁移](../../03-database-architecture/data-migration/data-migration-cutover.md)。

## 业务场景

- 适用：全文搜索、多条件筛选、复杂聚合报表、日志检索（ELK）。
- 不适用：小数据量简单查询（MySQL 索引足够）；强一致事务/频繁更新且要求实时可查的场景。
- 规模：分片数/副本数、字段 mapping（keyword vs text）、索引生命周期（ILM）决定集群成本。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 把 ES 当真源 | 数据丢失/不一致 | MySQL 为真相源，ES 可重建 |
| 写入后立即查 | 查不到（refresh 延迟） | 需要时显式 refresh（代价高） |
| 深分页 from/size | 内存/延迟爆炸 | search_after/scroll |
| 分片过多 | 管理开销/查询广播 | 按数据量规划分片 |
| mapping 动态推断 | 类型错乱（如 IP 变 text） | 显式 mapping |
| 高基数聚合 | 内存压力 | 预聚合/近似聚合 |

## 性能

未实测。ES 查询吞吐/延迟取决于分片、mapping、查询类型；不写具体数据。

## 方案权衡

| 方案 | 收益 | 代价 | 适用 |
|---|---|---|---|
| MySQL 索引 | 强一致、简单 | 全文检索弱 | 事务型查询 |
| MySQL + ES（读写分离） | 搜索强、读扩展 | 同步/运维/最终一致 | 电商搜索/报表 |
| 仅 ES | 查询灵活 | 无强一致、运维成本 | 日志/只读搜索 |

## 项目映射

- [交易项目](../../10-projects/project-01-trading-platform/README.md)：订单搜索需求出现后可评估 ES 读模型（当前未实现）。
- [配置项目](../../10-projects/project-03-config-governance/README.md)：配置检索不在范围。

## 验收

- 资产：draft（理论）。
- 个人：能解释倒排索引/refresh/分片与深分页代价，并给出 MySQL+ES 同步与一致性方案。

## 演进与复盘

遗留：未安装 ES 做索引/查询/深分页实验；未评估 binlog 同步链路。
