---
topic-id: sql-optimization-explain
stage: L-P2
status: experimentally-verified
target-level: L4
evidence: theory + experiment
env: MySQL 8.0.45（本机临时实例）；实验 E08；未做生产规模压测
prerequisites:
  - ../README.md
  - ../../03-database-architecture/mysql/index-optimization/index-explain-deep-pagination.md
updated: 2026-12-22
---

# SQL 优化与执行计划：索引、深分页与慢查询

## 学习目标

能读懂 `EXPLAIN` 的 type/key/rows，能解释深分页为什么慢以及游标分页为什么快，能为慢 SQL 设计索引并验证前后对比。

## 前置检查

1. `EXPLAIN` 的 type 有哪些关键级别？`ALL`/`index`/`ref`/`range` 有何差异？
2. `LIMIT 100000,20` 为什么慢？它扫描了多少行？
3. 联合索引 `(a,b,c)` 的最左前缀原则是什么？
4. 索引失效的常见原因（函数、隐式转换、前导模糊）？
5. 覆盖索引与回表的区别？

## 原理与架构

- **执行计划**：`EXPLAIN` 看 `type`（访问类型）、`key`（使用索引）、`rows`（预估扫描行数）、`Extra`（Using index/Using filesort）。
- **深分页**：`LIMIT offset, size` 需要先扫描并丢弃 offset 行，offset 越大越慢；游标分页用 `WHERE id > :lastId ORDER BY id LIMIT size` 走索引范围扫描。
- **联合索引**：最左前缀；范围查询之后的列无法用于索引过滤（可覆盖但非过滤）。
- **索引失效**：列上做函数/运算、隐式类型转换、前导 `%` 模糊、`OR` 不匹配、优化器判断回表成本过高。
- **覆盖索引**：查询列都在索引里，避免回表。

```mermaid
flowchart LR
  Q[慢 SQL] --> E[EXPLAIN]
  E --> T{type 差?}
  T -->|ALL/index 全扫| I[加/改索引]
  T -->|深分页| C[改游标分页]
  T -->|回表多| V[覆盖索引/减少列]
  I --> R[复测 EXPLAIN]
```

## 源码定位

概念 + 执行计划验证；未核对 MySQL 优化器源码。

## 最小实现

- E08 实验：20 万行 `e08_order`，`user_id` 索引前 `type=index rows=100020`；建 `(user_id, created_at)` 后 `type=ref key=idx_user_created rows=40`；游标分页 `type=range`。
- 报告见 [E08 验证](../../10-projects/project-04-performance-lab/e08-mysql-slow-sql/verification.md)。
- 交易项目 T-P1 订单列表使用游标分页（`user_id + id`），测试覆盖返回条数。

## 业务场景

- 适用：订单列表、日志查询、后台导出等大表读。
- 不适用：数据量很小（< 万级）可不过度设计索引；写多读少注意索引写放大。
- 规模：20 万行实验只能证明执行计划变化，不能推算千万级生产延迟。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 深分页 offset 大 | 扫描行数剧增 | 游标分页/延迟关联 |
| 索引未命中 | 全表扫描 | 联合索引/改写条件 |
| 索引过多 | 写放大、空间 | 按查询设计最小集合 |
| 隐式转换 | 索引失效 | 统一类型 |
| 只看平均耗时 | 掩盖慢查询 | 看 rows/慢日志/分位 |

## 性能

E08 用 `EXPLAIN rows` 作为主要证据（20 万行，索引前 rows=100020 → 索引后 rows=40）。未做生产规模压测，不写 QPS 结论。

## 方案权衡

| 方案 | 收益 | 代价 | 适用 |
|---|---|---|---|
| 加联合索引 | 减少扫描行 | 写放大/空间 | 固定查询 |
| 游标分页 | 避免 offset 扫描 | 需稳定排序键 | 无限滚动/列表 |
| 延迟关联 | 先取主键再回表 | SQL 复杂 | 深分页保留 offset |
| 归档/分表 | 减少单表量 | 复杂度 | 超大数据 |

## 项目映射

- [交易项目](../../10-projects/project-01-trading-platform/README.md)：订单游标分页与索引（T-P1）。
- E08：[e08-mysql-slow-sql](../../10-projects/project-04-performance-lab/e08-mysql-slow-sql/README.md)。

## 验收

- 机器：`powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e02-e12.ps1`（E08 部分），报告 `10-projects/project-04-performance-lab/e08-mysql-slow-sql/verification.md`，结果 PASS。
- 个人：能对一条慢 SQL 给出 EXPLAIN 判断与优化前后验证。

## 演进与复盘

遗留：未在千万级数据验证；未做慢日志采集与自动巡检。
