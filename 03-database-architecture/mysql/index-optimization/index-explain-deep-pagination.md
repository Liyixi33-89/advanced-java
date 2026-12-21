---
topic-id: index-explain-deep-pagination
stage: L-P2
status: experimentally-verified
target-level: L4
evidence: theory + experiment
env: MySQL 8.0.45 临时实例（端口 13306）；实验 E08
prerequisites:

  - ../../README.md
  - ../innodb-internals/innodb-storage-structure.md
updated: 2026-12-21
---

# 索引、EXPLAIN 与深分页

## 学习目标

能用 `EXPLAIN` 判断访问类型、扫描行数与索引使用，能识别深分页问题并给出游标分页/覆盖索引方案，能用真实数据验证前后差异。

## 前置检查

1. `type` 常见值 `const/ref/range/index/ALL` 含义与优劣？
2. 什么是回表、覆盖索引？`Extra: Using index` 表示什么？
3. `LIMIT 100000,20` 为什么慢？如何改？
4. 最左前缀原则在联合索引上如何生效？
5. 索引过多为什么影响写入？

## 原理与架构

- B+Tree 索引按最左前缀排序；联合索引 `(a,b,c)` 可支持 `a`、`a,b`、`a,b,c` 查询。
- `EXPLAIN` 关键列：`type`、`key`、`rows`（估算扫描行）、`Extra`（Using index 覆盖索引、Using where、Using filesort）。
- **深分页**：`OFFSET` 需扫描并丢弃前面所有行；优化为游标分页 `WHERE id > lastId ORDER BY id LIMIT n` 或延迟关联。
- **回表**：二级索引查到主键再查聚簇索引；覆盖索引可避免。
- 写放大：每个二级索引都需维护 B+Tree，索引越多写入越慢、占用 Buffer Pool。

## 源码定位

无 MySQL 源码核对；依据官方 EXPLAIN 文档与 E08 实测。

## 最小实现

E08：[e08-mysql-slow-sql](../../../10-projects/project-04-performance-lab/e08-mysql-slow-sql/README.md)（临时 MySQL 8.0.45，20 万行 `e08_order`）：

- 索引前按 `user_id` 查询 `type=index`、`rows=100020`（全表扫描）；
- 建 `(user_id, created_at)` 后 `type=ref`、`key=idx_user_created`、`rows=40`；
- 游标分页 `WHERE id > 100000` `type=range`、`rows=100000`、`Using where`。
实际输出见 [verification](../../../10-projects/project-04-performance-lab/e08-mysql-slow-sql/verification.md)。CLI 计时含启动开销，不作性能对比结论。

## 业务场景

- 适用：按用户查订单、商品/日志列表分页、多条件筛选。
- 不适用：全表聚合统计（走宽表/ES/离线）；超大数据量需分库分表。
- 规模：单表超千万需评估分片或归档。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 深层 OFFSET | 扫描丢弃大量行 | 游标分页/延迟关联 |
| 函数包裹列 | 索引失效 | 改写条件 |
| 索引过多 | 写慢/占内存 | 按查询模式精简 |
| 联合索引顺序错 | 无法命中 | 高区分度列靠左 |
| 分页统计总数 | COUNT 大表慢 | 近似/异步统计 |

## 性能

E08 只证明访问路径变化（`index`→`ref`/`range`），不提供吞吐数据；耗时需同环境多次压测才可下结论。

## 方案权衡

| 方案 | 收益 | 代价 | 适用 |
|---|---|---|---|
| 添加联合索引 | 命中索引 | 写放大 | 高频查询 |
| 游标分页 | 稳定索引扫描 | 不能跳页 | 滚动列表 |
| 宽表/ES | 多条件查询 | 同步复杂度 | 搜索/报表 |

## 项目映射

- [交易项目](../../../10-projects/project-01-trading-platform/README.md) 订单列表按 `user_id`/状态分页使用游标；索引按查询模式设计。

## 验收

- 资产：E08 已 PASS（EXPLAIN 证据），见 verification.md。
- 个人：能给一条慢 SQL 做 EXPLAIN 判断并改写，完成 20 万行实验复现。

## 演进与复盘

遗留：未测深分页真实延迟对比（需避免 CLI 启动噪声）；未做索引写入影响实验。
