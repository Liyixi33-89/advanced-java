# 项目一 T-P3 · 性能实测与容量分析

> 状态：**T-P3 已跑本机微基准（真实 HTTP + 真实 MySQL）**；不是生产容量结论。原始输出见 [verification.md](verification.md)。

## 实测（2026-12-22）

| 项 | 值 |
|---|---|
| 负载 | 16 并发线程、200 次下单请求（`POST /api/orders`），单 SKU 库存 100000 |
| 环境 | Windows 11 / amd64 / 16 CPU；Temurin 21.0.12.1；MySQL 8.0.45（本机临时实例 13306）；Spring Boot 3.2.5 |
| 命令 | `mvn -o -B -f .../pom.xml test "-Dtest=OrderLoadBenchTest" "-Dbench=true" "-Dbench.threads=16" "-Dbench.requests=200"` |
| 原始输出 | `BENCH orderCreate threads=16 requests=200 success=200 failed=0 errorRate=0.00% elapsedMs=1496 qps=133.7 P50=63ms P95=752ms P99=752ms cpu=16 java=21.0.12.1` |

**局限**：单机回环、压测客户端与服务端同机、请求量小、无预热、无真实网络与热点分布；P95/P99 明显高于 P50 说明排队尾部。**不得**写成生产 QPS 或 SLA。

## 目标与现实的差距（练习目标）

| 指标 | 练习目标 | 当前实测 |
|---|---|---|
| 下单 P99 | < 200ms | 752ms（仅 200 次/本机同机，未优化） |
| 并发扣减超卖 | 0 | 0（T-P1 100 并发抢 10 成功 10） |
| 订单查询 P99 | < 100ms | 未压测（仅游标分页正确性测试） |

## 后续（未做）

- 独立压测机、预热、长时间稳定性、混合负载（下单+支付+Outbox）。
- 限流阈值标定（当前 `trading.rate-limit.order-permits-per-second` 默认 200 为配置默认，未经压测校准）。
- 容量估算：数据库连接数 = 分片数 × 池大小；热点库存行锁竞争；Outbox 积压。

## 已可借用的机制证据

- [E08 MySQL 索引与深分页](../project-04-performance-lab/e08-mysql-slow-sql/verification.md)：20 万行索引前后 EXPLAIN。
- [E12 本机 HTTP 微基准](../project-04-performance-lab/e12-load-testing/verification.md)：仅单机回环，不是生产 QPS。

## 关联

[ARCH.md](ARCH.md)、[DB.md](DB.md)、[TASK.md](TASK.md)。
