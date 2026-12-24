---
topic-id: case-trading-hot-stock
stage: L-P5
status: draft
target-level: L5
evidence: experiment + theory
env: Spring Boot 3.2.5 / MySQL 8.0.45 / Redis 3.0.504 / JDK 21 / 本机微基准
prerequisites:

  - ../README.md
  - ../../01-roadmap/phase-plan.md
updated: 2026-12-24
---

# 案例：交易下单与热点库存的并发治理

> 证据类型：实验（E08/E12/E19 + 交易项目 T-P1/T-P3 真实 MySQL 测试与微基准）。**不是**生产事故或生产容量数据。

## 背景与约束

交易项目（`10-projects/project-01-trading-platform`）实现下单链路：校验 → 库存预占 → 订单 + Outbox 同事务 → 支付回调 → 对账。约束：

- 库存不能超卖（并发扣减必须正确）；
- 下单接口要限流 + 熔断保护；
- 单机 MySQL 8.0.45、无分库分表；
- 目标是练习，不是生产容量承诺（`BENCHMARK.md` 明确声明）。

## 证据来源

| 结论 | 证据 | 类型 |
|---|---|---|
| 100 并发抢 10 库存成功 10、超卖 0 | T-P1 并发扣减测试（真实 MySQL） | 实验 |
| 下单微基准 16 并发 / 200 请求：QPS 133.7，P50=63ms，P95=P99=752ms | `BENCHMARK.md` 原始输出 | 实验（本机微基准，非生产） |
| 条件更新防超卖（`UPDATE stock SET ... WHERE stock >= ?`） | T-P1 实现与测试 | 实验 |
| 连接池耗尽表现：第 3 个连接 817ms 超时抛 `SQLTransientConnectionException`；泄漏耗尽后归还即恢复 | E19 | 实验 |
| 死锁：相反加锁顺序触发 1213；相同顺序无死锁 | E18 | 实验 |
| 深分页/索引：无索引全表扫描 100020 行 → 建 `(user_id, created_at)` 后 `ref` 40 行 | E08 | 实验（EXPLAIN 为准） |
| 限流：本地令牌桶 + Redis 固定/滑动窗口；集群配额按实例均分（1s 缓存同步） | T-P3 / ADR-009 | 实验 |

## 架构与关键决策

```mermaid
flowchart LR
  A["POST /api/orders"] --> B["OrderGuard: 限流(本地/Redis/集群配额) + 熔断"]
  B --> C["@Transactional 下单"]
  C --> D["UPDATE stock SET reserved = reserved + 1 WHERE sku_id=? AND stock - reserved >= 1"]
  D --> E["INSERT order + outbox（同事务）"]
  E --> F["OutboxDispatcher 投递 Kafka"]
```

- **防超卖**：条件更新（乐观并发）而不是「先查后改」，单条 SQL 原子完成；无超卖由唯一约束 + 条件更新共同保证。
- **本地事务边界**：订单、库存、Outbox 在同一 `@Transactional`（E16 验证传播/Rollback 语义），提交后由 OutboxDispatcher 投递（ADR-004）。
- **保护链路**：`OrderGuard` 三层——集群配额（多实例均分总配额，1s 缓存同步）→ Redis 固定/滑动窗口 → 本地令牌桶；下游 DB 失败反馈熔断器。
- **索引与分页**：订单查询用游标分页（`WHERE id > ?`）替代 `LIMIT offset`（E08）。

## 结果与代价

- **收益**：并发正确性（0 超卖）、下单链路有保护、可观测（Micrometer + `/actuator/metrics`）。
- **代价**：
  - 本机微基准 P95/P99=752ms 远高于目标 200ms，尾部延迟来自排队（未优化）；
  - 热点 SKU 行锁竞争：条件更新会行锁，极端热点下需分段库存（未实现）；
  - Redis 限流多一次网络往返；集群配额缓存在 1s 内可能滞后；
  - 单机 MySQL、无分库分表，容量受限。

## 替代方案与权衡

| 方案 | 收益 | 代价 | 适用 |
|---|---|---|---|
| 条件更新（本文） | 简单、原子、无锁重试 | 热点行锁竞争 | 中等并发 |
| Redis 原子扣减 + 异步落库 | 高并发 | 一致性与回补复杂 | 秒杀级 |
| 分段库存（库存分桶） | 降低行锁竞争 | 实现复杂 | 极端热点 |
| 悲观锁 `SELECT ... FOR UPDATE` | 简单 | 锁等待、死锁风险（E18） | 低并发 |

## 复盘

- **做对**：先保证正确性（防超卖、幂等、Outbox），再谈性能；用小实验验证机制（E18/E19/E16）。
- **待改进**：缺独立压测机与预热；P99 未达标；热点行锁未做分段；限流阈值未标定。
- **可迁移结论**：并发正确性靠存储层约束/条件更新，不靠内存判断；连接池与锁等待是尾部延迟的常见根因。

## 关联

- [交易项目](../../10-projects/project-01-trading-platform/README.md)、[BENCHMARK.md](../../10-projects/project-01-trading-platform/BENCHMARK.md)
- [E08](../../10-projects/project-04-performance-lab/e08-mysql-slow-sql/verification.md)、[E18](../../10-projects/project-04-performance-lab/e18-mysql-deadlock/verification.md)、[E19](../../10-projects/project-04-performance-lab/e19-hikari-pool/verification.md)
- [ADR-004](../../decisions/ADR-004-transaction-consistency.md)、[ADR-009](../../decisions/ADR-009-rate-limit-strategy.md)
