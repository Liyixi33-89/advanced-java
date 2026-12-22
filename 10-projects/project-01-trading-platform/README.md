# 项目一：高并发电商交易系统

> 状态：**T-P0～T-P3 已完成并通过真实 MySQL 测试（42 项，含真实 Kafka 4.1.2 与 Redis 限流验证）**。不得把本机微基准当生产系统。

## 产物索引

| 产物 | 文件 | 状态 |
|---|---|---|
| PRD | [PRD.md](PRD.md) | T-P0/T-P1/T-P2 已落地 |
| 架构 | [ARCH.md](ARCH.md) | 模块化单体 |
| 数据库 | [DB.md](DB.md) + `src/main/resources/db/schema.sql` | T-P1/T-P2 表已建 |
| API | [API.md](API.md) + `interfaces/` | T-P1 最小接口已实现 |
| ADR | [ADR-004](../../decisions/ADR-004-transaction-consistency.md)、[ADR-005](../../decisions/ADR-005-project-modular-monolith.md)、[ADR-006](../../decisions/ADR-006-project-tech-stack.md)、[ADR-008](../../decisions/ADR-008-message-broker-selection.md)、[ADR-009](../../decisions/ADR-009-rate-limit-strategy.md) | 均已 accepted |
| TASK | [TASK.md](TASK.md) | T-P0～T-P3 完成（真实 MQ/多实例未做） |
| TEST | [TEST.md](TEST.md) + `src/test/` | 19 项 JUnit 通过（真实 MySQL 8.0.45） |
| BENCHMARK | [BENCHMARK.md](BENCHMARK.md) | 计划，无压测数据 |
| DEPLOY | [DEPLOY.md](DEPLOY.md) | 计划 |
| RETRO | [RETRO.md](RETRO.md) | T-P0～T-P2 复盘 |
| 验证 | [verification.md](verification.md) | 资产 PASS（含 Kafka/Redis 实测） |

## 代码结构

```text
src/main/java/dev/growth/trading/
├── TradingApplication.java
├── common/        ApiResult/BizException/GlobalExceptionHandler/TraceIdFilter/TraceContext
├── domain/        OrderStatus/StockRepository/OrderRepository/OutboxRepository/PaymentRepository/
│                  SkuRepository/StockReserveRepository/IdempotentRepository
├── application/   OrderService/PaymentService/OutboxDispatcher/OutboxConsumer/
│                  StockReserveExpiryService/ReconService/MessageSink/OutboxProperties/OutboxMaintenanceJob
└── interfaces/    OrderController/PaymentController
src/main/resources/db/schema.sql   T-P1/T-P2 建表
src/test/java/...                  JUnit 5 状态机单测 + 真实 MySQL 集成/故障测试
```

## 运行方式

```powershell
# 需可连的 MySQL 8 数据库（测试用临时实例 13306）

mvn -o -B -f 10-projects/project-01-trading-platform/pom.xml test
```

生产配置通过环境变量 `DB_URL`/`DB_USER`/`DB_PASSWORD` 覆盖，不提交凭据。定时任务默认关闭（`trading.jobs.enabled=true` 开启）。

## 当前边界

- 已实现：商品/SKU 最小表、库存条件更新、下单幂等、订单+Outbox 事务、订单状态机、Mock 支付回调、取消释放库存、游标分页、Outbox 投递/重试/死信、消费端幂等、预占超时释放、对账。
- 未实现（T-P3）：压测、限流熔断、可观测性指标；真实 MQ 接入（当前 `MessageSink` 日志实现）；真实支付渠道；Flyway 迁移（当前 Spring SQL init）。
- 机制正文在 [02](../../02-java-advanced/README.md)/[03](../../03-database-architecture/README.md)/[04](../../04-distributed-system/README.md)，不在此复制。
