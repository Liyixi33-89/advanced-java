---
topic-id: innodb-storage-structure
stage: L-P2
status: draft
target-level: L4
evidence: theory
env: MySQL 8.0 参考；本轮未做 InnoDB 内部实验
prerequisites:

  - ../../README.md
  - ../../../01-roadmap/phase-plan.md
updated: 2026-12-21
---

# InnoDB 存储结构：页、Buffer Pool、Redo/Undo

## 学习目标

能解释 InnoDB 以页为单位的存储、Buffer Pool 的作用、Redo Log 与 Undo Log 的分工，能判断一次写入大致触发了哪些 IO 与日志。

## 前置检查

1. InnoDB 默认页大小？B+Tree 叶子节点存放什么？
2. Buffer Pool 中脏页什么时候刷盘？为什么需要 Redo Log？
3. Redo Log 和 Binlog 各自解决什么问题？两阶段提交是什么顺序？
4. Undo Log 的作用是什么？与 MVCC 的关系？
5. 什么是 Change Buffer？对哪些索引有效？

## 原理与架构

- **页**：默认 16KB，数据页、索引页、Undo 页等；B+Tree 非叶子存 key+页号，叶子存行或主键+rowid。
- **Buffer Pool**：缓存数据页/索引页，LRU 变体（young/old 分区）防止全表扫描污染热点；脏页异步刷盘。
- **Redo Log**：WAL，记录物理逻辑变更，保证崩溃恢复（crash-safe）；顺序写、循环写。
- **Undo Log**：记录旧版本，用于回滚 + MVCC 读一致性；长事务导致 Undo 膨胀。
- **Binlog**：Server 层逻辑日志，用于复制与恢复；与 Redo 的两阶段提交保证主从一致。
- **Change Buffer**：对非唯一二级索引的写缓冲，减少随机读；唯一索引需读页检查唯一性，不适用。
- **Double Write**：防页部分写损坏。

```mermaid
flowchart LR
  SQL --> BP[Buffer Pool 修改页]
  BP --> RL[Redo Log 顺序写]
  BP --> UL[Undo Log]
  SQL --> BL[Binlog]
  RL -->|刷盘| Disk[(数据文件)]
  BP -->|脏页刷盘| Disk
```

## 源码定位

本轮未核对 MySQL 源码；以官方文档 `dev.mysql.com/doc/refman/8.0/en/innodb-storage-structure.html` 等方法论为准（未联网逐条核对）。

## 最小实现

无数据库内部实验；E08 只做索引/EXPLAIN 层面验证（见 03 模块 index-optimization）。

## 业务场景

- 适用：解释大事务、长事务、慢查询、主从延迟根因。
- 不适用：直接调参而不看业务负载。
- 规模：Buffer Pool 应命中热点数据；数据量远超内存时注意随机 IO。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 大事务 | Undo 膨胀、主从延迟、锁持有久 | 拆分、批量提交 |
| Buffer Pool 太小 | 磁盘 IO 抖动 | 按热点/数据量评估，不盲目设大 |
| 脏页刷盘突增 | 抖动 | 监控 checkpoint/IO |
| Redo 写满 | 写入阻塞 | 控制大事务、监控 |
| Change Buffer 过大 | 崩溃恢复慢 | 监控，写多读少场景 |

## 性能

未实测。关键观测：Buffer Pool 命中率、redo/undo 生成量、checkpoint age、InnoDB 行锁等待。

## 方案权衡

| 方案 | 收益 | 代价 | 适用 |
|---|---|---|---|
| 加大 Buffer Pool | 减少 IO | 内存成本 | 数据可缓存 |
| 拆分事务 | 减少锁/Undo | 业务一致性需设计 | 大事务 |
| 读写分离 | 分摊读 | 延迟一致性 | 读多写少 |

## 项目映射

- [交易项目](../../../10-projects/project-01-trading-platform/README.md) 的订单/库存表按 InnoDB 特性做索引与事务边界设计。

## 验收

- 资产：draft（理论）。
- 个人：能画出一次 UPDATE 的 Redo/Undo/Binlog 流程并解释两阶段提交。

## 演进与复盘

遗留：需在临时 MySQL 做 Buffer Pool/大事务实验；未做源码级核对。
