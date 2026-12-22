---
topic-id: mysql-performance-governance
stage: L-P2
status: draft
target-level: L4
evidence: theory + experiment
env: MySQL 8.0.45（本机临时实例）；实验 E08；未做慢日志采集/压测
prerequisites:
  - ../README.md
  - ../index-optimization/index-explain-deep-pagination.md
  - ../../../07-performance-engineering/sql-optimization/sql-optimization-explain.md
updated: 2026-12-22
---

# MySQL 性能治理：慢查询、索引与连接管理

## 学习目标

能建立 MySQL 性能治理的最小闭环（慢查询采集 → 分析 → 索引/改写 → 复测），能管理连接数/连接池与长事务，能说明容量监控指标（QPS/TPS、缓冲池命中、锁等待、复制延迟）与治理优先级。

## 前置检查

1. 慢查询日志怎么开？`long_query_time` 设多少合适？
2. `EXPLAIN` 之外，`EXPLAIN ANALYZE` 能多告诉你什么？
3. 索引不是越多越好——为什么？如何评估索引收益？
4. 连接数打满的常见原因？连接池怎么配？
5. 长事务会带来哪些问题？（锁等待、undo 膨胀、主从延迟）

## 原理与架构

- **治理闭环**：采集（慢查询日志/`performance_schema`）→ 排序（按总耗时 = 执行次数 × 单次耗时）→ 分析（`EXPLAIN`/`EXPLAIN ANALYZE`）→ 优化（索引/改写/分页）→ 复测对比基线。
- **慢查询日志**：`slow_query_log=ON`、`long_query_time`、`log_queries_not_using_indexes`（慎用，量大）；`mysqldumpslow`/`pt-query-digest` 汇总。
- **索引治理**：
  - 按查询设计联合索引（最左前缀）；
  - 避免冗余/低选择性索引（写放大、优化器误选）；
  - 覆盖索引用 `Using index` 减少回表；
  - 用 `EXPLAIN` 的 `rows`/`type` 验证（E08：索引前 rows=100020 → 索引后 40）。
- **连接管理**：`max_connections` 与连接池上限匹配；连接泄漏/长连接占用；`wait_timeout` 回收空闲连接；连接池（HikariCP）配置 `maximumPoolSize` 与超时。
- **长事务**：监控 `information_schema.innodb_trx`；避免事务内含 RPC/慢查询；大事务拆批。
- **监控指标**：QPS/TPS、Buffer Pool 命中率、`Threads_running`、锁等待、复制延迟（Seconds_Behind_Master）、慢查询数量。

```mermaid
flowchart LR
  A[慢查询日志] --> B[按总耗时排序]
  B --> C[EXPLAIN 分析]
  C --> D{原因}
  D -->|全表扫| E[加索引]
  D -->|深分页| F[游标分页]
  D -->|锁等待| G[拆事务/减锁范围]
  E --> H[复测基线对比]
  F --> H
  G --> H
```

## 源码定位

未核对 MySQL 源码；以实机 `EXPLAIN` 与官方文档为准。

## 最小实现

- E08（真实 MySQL 8.0.45，20 万行）：索引前 `type=index rows=100020`；建 `(user_id, created_at)` 后 `type=ref key=idx_user_created rows=40`；游标分页 `type=range`。见 [E08 验证](../../../10-projects/project-04-performance-lab/e08-mysql-slow-sql/verification.md)。
- 交易项目 T-P1：订单列表用游标分页（`user_id + id`），索引支撑；真实 MySQL 19 项测试通过，见 [交易验证](../../../10-projects/project-01-trading-platform/verification.md)。

## 业务场景

- 适用：慢查询增多、连接数打满、数据库 CPU 高、主从延迟。
- 不适用：单机小数据量无慢查询（不必过度治理）。
- 规模：慢查询日志与 `performance_schema` 在高 QPS 下有开销，需低峰或采样。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 不看总耗时只看单次 | 优化错对象 | 次数×单次耗时排序 |
| 索引过多 | 写放大/误选索引 | 精简索引、看 EXPLAIN |
| 连接池过大 | DB 连接打满 | 限流 + 合理池大小 |
| 长事务 | 锁等待/undo 膨胀 | 拆事务 + 监控 |
| `log_queries_not_using_indexes` 全开 | 日志暴涨 | 慎用/限流 |
| 生产直接压测 | 影响线上 | 隔离环境/影子流量 |

## 性能

E08 的 `rows` 变化（100020 → 40）证明索引效果，不是 QPS 结论；未做生产压测。

## 方案权衡

| 方案 | 收益 | 代价 | 适用 |
|---|---|---|---|
| 慢日志 + EXPLAIN 治理 | 直接有效 | 需持续巡检 | 通用 |
| 只加索引不做验证 | 快 | 可能无效/写放大 | 不推荐 |
| 换硬件/加机器 | 快 | 成本高、掩盖问题 | 临时止血 |
| 读写分离 + 治理 | 读扩展 | 复制延迟 | 读多写少 |

## 项目映射

- [交易项目](../../../10-projects/project-01-trading-platform/README.md)：游标分页与索引；T-P3 计划压测。
- [SQL 优化](../../../07-performance-engineering/sql-optimization/sql-optimization-explain.md)：E08 的方法论视角。

## 验收

- 机器：`powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e02-e12.ps1`（E08），报告 PASS。
- 个人：能给出一个 MySQL 性能治理方案（采集/分析/优化/复测）与指标清单。

## 演进与复盘

遗留：未开慢查询日志做真实巡检；未做连接池/长事务实验；未做复制延迟治理实验。
