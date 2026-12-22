# 数据架构与存储治理

> 状态：**正文已建**（mysql/redis/通用子域均有正文，含 E08/E09 实验）；个人学习与能力验收仍待完成。

## 定位

从“会建表、会写 SQL”升级为“能设计数据架构、治理容量与一致性”。覆盖 MySQL 内核、Redis 体系、分库分表、数据迁移与一致性边界。与 [04-distributed-system](../04-distributed-system/README.md) 的边界：单机/存储内核机制在此，跨服务一致性协议在 04。

## 前置

- [阶段计划](../01-roadmap/phase-plan.md) L-P2
- [版本政策](../00-governance/version-policy.md)：MySQL、Redis 具体版本在实施前做 ADR
- [线程池试点](../02-java-advanced/thread-pool/task.md)个人验收后再进入本模块

## 学习顺序

1. InnoDB 存储结构与 B+Tree、索引设计、执行计划
2. MVCC、锁与事务隔离
3. 主从复制与延迟治理
4. 分库分表、数据迁移与对账
5. Redis Cluster、缓存一致性、热点 Key、内存治理
6. 数据一致性专题

## 主题索引

| 子域 | 主题 | 状态 |
|---|---|---|
| mysql | [总览](mysql/mysql-engine-overview.md)、[InnoDB](mysql/innodb-internals/innodb-storage-structure.md)、[索引与深分页](mysql/index-optimization/index-explain-deep-pagination.md)（E08）、[MVCC 与锁](mysql/transaction-and-lock/mvcc-next-key-lock.md)、[分库分表与迁移](mysql/sharding/sharding-and-migration.md)、[主从复制](mysql/replication/replication-lag-governance.md)、[性能治理](mysql/performance-governance/mysql-performance-governance.md) | draft/experimental |
| redis | [总览](redis/redis-overview.md)、[缓存穿透与一致性](redis/cache-consistency/cache-penetration-consistency.md)（E09）、[热点 Key 治理](redis/hotkey-governance/redis-hotkey-governance.md)、[内存治理](redis/memory-governance/redis-memory-governance.md)、[Cluster 架构](redis/cluster-architecture/redis-cluster-architecture.md) | draft/experimental |
| 通用 | [data-migration](data-migration/data-migration-cutover.md) / [data-consistency](data-consistency/data-consistency-rules.md) | draft |

## 本模块 Gate

引用 [质量 Gate](../00-governance/quality-gates.md)。特有验收：给出索引与容量方案、迁移校验与数据对账、缓存一致性边界与热点治理实验；禁止用示例数据冒充压测结果。

## 关联项目

- [交易项目](../10-projects/project-01-trading-platform/README.md)：库存、资金与幂等的唯一实现载体。

## 目录入口（仅索引）

- [mysql](mysql/README.md)
- [mysql/innodb-internals](mysql/innodb-internals/README.md)
- [mysql/index-optimization](mysql/index-optimization/README.md)
- [mysql/transaction-and-lock](mysql/transaction-and-lock/README.md)
- [mysql/sharding](mysql/sharding/README.md)
- [mysql/replication](mysql/replication/README.md)
- [mysql/performance-governance](mysql/performance-governance/README.md)
- [redis](redis/README.md)
- [redis/cluster-architecture](redis/cluster-architecture/README.md)
- [redis/cache-consistency](redis/cache-consistency/README.md)
- [redis/hotkey-governance](redis/hotkey-governance/README.md)
- [redis/memory-governance](redis/memory-governance/README.md)
- [data-migration](data-migration/README.md)
- [data-consistency](data-consistency/README.md)
