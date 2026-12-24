# 架构案例库

> 状态：**5 个案例正文已建**（均基于实验/项目证据，draft，个人评审待完成）。

## 定位

收录可追溯的真实案例分析：背景、约束、决策、结果、代价与复盘。与 [06-system-architecture](../06-system-architecture/README.md) 的边界：06 讲设计方法与原则，11 讲带证据的具体案例；案例不复制项目正文，只链接并给出结论。

## 前置

- [架构评审提示词](../.ai/prompts/architecture-review.md)
- [ADR 模板](../.ai/templates/adr.md)
- [故障分析提示词](../.ai/prompts/failure-analysis.md)

## 案例索引

| 分类 | 主题 | 状态 | 案例 |
|---|---|---|---|
| high-concurrency | 高并发场景下的瓶颈与治理 | draft | [交易下单与热点库存并发治理](high-concurrency/case-trading-hot-stock.md) |
| large-scale-data | 大规模数据存储与迁移 | draft | [MySQL 索引、深分页与数据量增长](large-scale-data/case-mysql-index-and-deep-pagination.md) |
| distributed-transaction | 分布式事务落地与回退 | draft | [Outbox 与 RocketMQ 事务消息对比](distributed-transaction/case-outbox-vs-rocketmq-tx.md) |
| high-availability | 故障、容灾与恢复 | draft | [调度平台 quorum、租约与旧任期拒绝](high-availability/case-etcd-quorum-and-lease.md) |
| architecture-evolution | 架构演进与重构 | draft | [单体到模块化单体](architecture-evolution/case-monolith-to-modules.md) |

## 本模块 Gate

引用 [质量 Gate](../00-governance/quality-gates.md)。特有要求：每条案例必须标注证据来源（理论 / 源码核对 / 实验 / 可脱敏生产经验）；**没有证据的案例写“暂无”，不编造事故、性能数字或恢复时长**。

## 关联项目

- [交易](../10-projects/project-01-trading-platform/README.md)、[调度](../10-projects/project-02-distributed-scheduler/README.md)、[配置](../10-projects/project-03-config-governance/README.md)的稳定结论可沉淀为案例。

## 目录入口（仅索引）

- [high-concurrency](high-concurrency/README.md)
- [large-scale-data](large-scale-data/README.md)
- [distributed-transaction](distributed-transaction/README.md)
- [high-availability](high-availability/README.md)
- [architecture-evolution](architecture-evolution/README.md)
