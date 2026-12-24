---
topic-id: case-mysql-index-and-deep-pagination
stage: L-P5
status: draft
target-level: L5
evidence: experiment
env: MySQL 8.0.45（临时实例 13306）/ JDK 21
prerequisites:

  - ../README.md
  - ../../03-database-architecture/mysql/index-optimization/index-explain-deep-pagination.md
updated: 2026-12-24
---

# 案例：MySQL 索引、深分页与数据量增长

> 证据类型：实验（E08 真实 MySQL 20 万行）。**不是**生产数据（数据由脚本生成）。

## 背景与约束

订单列表查询需要按用户与时间筛选、分页。数据量增长后，`LIMIT offset, size` 深分页与缺索引是全表扫描的常见根因。

## 证据来源（E08）

| 场景 | 观测 |
|---|---|
| 无 `user_id` 索引 | `EXPLAIN type=index key=PRIMARY rows=100020`（全表扫描） |
| 建 `idx_user_created(user_id, created_at)` 后 | `EXPLAIN type=ref key=idx_user_created rows=40` |
| `LIMIT 100000,20` 深分页 | 估算扫描 10 万行；CLI 计时 79.5ms（含进程启动，不代表真实差距） |
| 游标分页 `WHERE id > 100000` | `EXPLAIN type=range key=PRIMARY rows=100000 Using where`；63.3ms（含 CLI 启动） |

> E08 局限：20 万行脚本数据、256M Buffer Pool、CLI 计时含启动开销 → **以 EXPLAIN 扫描行数为主要证据**，耗时差不作结论。

## 治理方案

- **索引**：按查询模式建联合索引（`user_id, created_at`）；避免过度索引（写放大）。
- **深分页**：游标分页（`WHERE id > last_id ORDER BY id LIMIT size`）+ 上一页最后一条的 id；或延迟关联（先取 id 再 join）。
- **数据量增长**：归档历史数据、按时间分区、必要时分库分表（未做）。
- **监控**：慢 SQL 日志 + `EXPLAIN` 定期检查。

## 结果与代价

- 收益：索引后扫描行数从 100020 → 40（2.5 万倍减少的估算扫描量）；游标分页避免 offset 全扫。
- 代价：游标分页不支持随机跳页；联合索引增加写入成本；历史数据归档需要任务。
- 遗留：未测百万/千万行；未做分区/分表；未做真实慢 SQL 日志采集。

## 替代方案与权衡

| 方案 | 收益 | 代价 | 适用 |
|---|---|---|---|
| 游标分页（本文） | 避免深 offset 扫描 | 不能跳页 | 列表流式浏览 |
| `LIMIT offset` + 覆盖索引 | 简单 | 深分页扫描 offset | 浅分页 |
| 延迟关联 | 保留跳页 | 需要回表一次 | 中等深分页 |
| ES 搜索 | 复杂查询快 | 同步与运维成本 | 多条件检索 |

## 复盘

- 做对：用 EXPLAIN 行数而不是 CLI 计时（排除启动开销影响）；索引设计贴合查询模式。
- 待改进：数据量未上百万；未做分区/分表；E08 未覆盖写放大。

## 关联

- [E08 MySQL 慢 SQL](../../10-projects/project-04-performance-lab/e08-mysql-slow-sql/verification.md)
- [index-explain-deep-pagination.md](../../03-database-architecture/mysql/index-optimization/index-explain-deep-pagination.md)
