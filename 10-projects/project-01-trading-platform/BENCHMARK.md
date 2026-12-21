# 项目一 T-P0 · 性能与容量分析草案

> 状态：**draft**（无本项目压测数据）。不得引用其他实验数字冒充本项目结果。

## 目标（练习值，待实测）

| 指标 | 目标 |
|---|---|
| 下单 P99 | < 200ms（单机练习目标） |
| 并发扣减超卖 | 0 |
| 订单查询 P99 | < 100ms（索引/游标分页） |

## 压测计划（T-P3）

- 工具：JMeter/Gatling 或自研 HTTP 基准（E12 模式）。
- 场景：下单链路、订单查询、并发扣减。
- 必须记录：硬件规格、实例数、负载模型、成功吞吐、错误率、P50/P95/P99、持续时间、原始输出路径。
- 禁止：把 sleep 微基准（如 E12）直接当生产容量。

## 已可借用的机制证据

- [E08 MySQL 索引与深分页](../project-04-performance-lab/e08-mysql-slow-sql/verification.md)：20 万行索引前后 EXPLAIN。
- [E12 本机 HTTP 微基准](../project-04-performance-lab/e12-load-testing/verification.md)：仅单机回环，不是生产 QPS。

## 容量估算（待 T-P1 后用真实数据填写）

- 数据库连接数 = 分片数 × 池大小（分片后核算）。
- 热点库存行的锁竞争评估。
- 消息/Outbox 积压与投递延迟。

## 关联

[ARCH.md](ARCH.md)、[DB.md](DB.md)、[TASK.md](TASK.md)。
