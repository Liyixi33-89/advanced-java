---
topic-id: mysql-engine-overview
stage: L-P2
status: draft
target-level: L4
evidence: theory
env: MySQL 8.0.45（本机临时实例，实验 E08 真实执行）；未做副本/分库实验
prerequisites:
  - ../README.md
  - ../../00-governance/version-policy.md
updated: 2026-12-22
---

# MySQL 引擎总览：存储、索引、事务与复制的边界

> 本篇是 mysql 子域的导航型正文：说明各子主题之间的依赖关系与选读顺序，不替代各子主题正文（避免重复）。

## 学习目标

能说清 MySQL 一条查询/写入经过的核心环节（连接 → 解析优化 → 执行 → InnoDB 存储），能按问题类型定位到对应子主题（存储结构/索引/事务与锁/复制/分片/性能治理），并知道哪些结论依赖版本。

## 前置检查

1. 一条 `SELECT` 在 MySQL 内部大致经过哪些步骤？
2. InnoDB 的页/区/段与 B+Tree 索引是什么关系？
3. 事务隔离级别由什么保证？（MVCC + 锁）
4. 主从复制默认异步会带来什么问题？
5. 分库分表解决什么问题、带来什么问题？

## 原理与架构

- **架构层次**：连接层（连接池/权限）→ Server 层（解析、优化器、执行器）→ 存储引擎层（InnoDB 默认）。
- **InnoDB 核心**：Buffer Pool（页缓存）、B+Tree 聚簇索引（主键即数据）、二级索引回表、redo/undo 日志、MVCC（ReadView）+ 行锁/间隙锁/next-key lock。
- **执行计划**：优化器基于统计信息选择索引与连接顺序；`EXPLAIN` 看 type/key/rows/Extra。
- **复制**：binlog → 从库回放；异步复制有延迟，半同步可缓解；主从切换与一致性需治理。
- **分库分表**：水平拆分键选择、跨分片查询/事务、数据迁移与对账（见 [分库分表](../../03-database-architecture/mysql/sharding/sharding-and-migration.md)）。
- **性能治理**：慢查询日志、索引设计、容量与连接数管理（见 [performance-governance](performance-governance/mysql-performance-governance.md)）。

```mermaid
flowchart LR
  C[连接/连接池] --> S[Server 层: 解析/优化/执行]
  S --> I[InnoDB: Buffer Pool/B+Tree/MVCC]
  I --> R[redo/undo]
  I --> B[binlog] --> SL[从库]
```

## 源码定位

未核对 MySQL 源码（C++）；以官方文档与实机实验为准（E08 真实 MySQL 8.0.45 执行 `EXPLAIN`）。

## 最小实现

- 实机验证：E08（20 万行 `e08_order`）：索引前 `type=index rows=100020` → 建 `(user_id, created_at)` 后 `type=ref rows=40`；游标分页 `type=range`。报告见 [E08 验证](../../10-projects/project-04-performance-lab/e08-mysql-slow-sql/verification.md)。
- 交易项目 T-P1/T-P2 在真实 MySQL 8.0.45 上跑 19 项测试（含状态机、并发扣减、Outbox、对账），见 [交易验证](../../10-projects/project-01-trading-platform/verification.md)。

## 业务场景

- 适用：所有使用 MySQL 的业务系统；本篇是进入子主题前的总览。
- 不适用：NewSQL/分布式数据库（架构差异较大，需另学）。
- 规模：单机容量上限决定何时考虑分库分表/读写分离。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 缺索引/全表扫 | 查询慢 | EXPLAIN + 索引设计 |
| 长事务 | 锁等待/undo 膨胀 | 拆小事务、监控 |
| 主从延迟 | 读写不一致 | 半同步/读主库兜底 |
| 连接数耗尽 | 请求排队 | 连接池 + 慢查询治理 |
| 分库后跨片查询 | 复杂度上升 | 分片键设计 + 聚合层 |
| 误以为可无限扩展 | 单机到顶 | 容量监控与拆分评估 |

## 性能

E08 给出执行计划变化（rows 100020 → 40），不是生产 QPS。交易项目未做 MySQL 压测（T-P3 计划）。

## 方案权衡

| 方案 | 收益 | 代价 | 适用 |
|---|---|---|---|
| 单机 MySQL + 索引/缓存 | 简单、事务强 | 扩展上限 | 多数业务 |
| 主从读写分离 | 读扩展 | 延迟/一致性 | 读多写少 |
| 分库分表 | 容量/写入扩展 | 复杂度高 | 超大数据量 |
| NewSQL | 分布式扩展 | 运维/生态 | 大规模新系统 |

## 项目映射

- [交易项目](../../10-projects/project-01-trading-platform/DB.md)：MySQL 8.0 表结构与索引。
- 子主题：[InnoDB 存储结构](innodb-internals/innodb-storage-structure.md)、[索引与深分页](index-optimization/index-explain-deep-pagination.md)、[MVCC 与锁](transaction-and-lock/mvcc-next-key-lock.md)、[主从复制](replication/replication-lag-governance.md)、[分库分表](sharding/sharding-and-migration.md)、[性能治理](performance-governance/mysql-performance-governance.md)。

## 验收

- 资产：draft + 真实 MySQL 8.0.45 实验与测试证据。
- 个人：能按问题类型说出该读哪个子主题、该用什么工具。

## 演进与复盘

遗留：未做副本/分库/慢查询治理实验；未核对 MySQL 8.0 源码实现细节。
