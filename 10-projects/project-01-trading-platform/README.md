# 项目一：高并发电商交易系统

> 状态：**T-P0 草案 + T-P1 最小实现已完成并通过真实 MySQL 测试（11 项）**；T-P2/T-P3 未开始。不得把 T-P1 当生产系统。

## 产物索引

| 产物 | 文件 | 状态 |
|---|---|---|
| PRD | [PRD.md](PRD.md) | draft |
| 架构 | [ARCH.md](ARCH.md) | draft |
| 数据库 | [DB.md](DB.md) + `src/main/resources/db/schema.sql` | T-P1 已建表（schema.sql） |
| API | [API.md](API.md) + `interfaces/` | T-P1 最小接口已实现 |
| ADR | [ADR-004](../../decisions/ADR-004-transaction-consistency.md)、[ADR-005](../../decisions/ADR-005-project-modular-monolith.md)、[ADR-006](../../decisions/ADR-006-project-tech-stack.md) | ADR-005/006 accepted；ADR-004 仍 proposed（待 T-P2） |
| TASK | [TASK.md](TASK.md) | T-P0 完成、T-P1 已落地、T-P2+ 未开始 |
| TEST | [TEST.md](TEST.md) + `src/test/` | 11 项 JUnit 测试通过（真实 MySQL 8.0.45） |
| BENCHMARK | [BENCHMARK.md](BENCHMARK.md) | 计划，无压测数据 |
| DEPLOY | [DEPLOY.md](DEPLOY.md) | 计划 |
| RETRO | [RETRO.md](RETRO.md) | T-P0/T-P1 复盘已补 |
| 验证 | [verification.md](verification.md) | T-P1 资产 PASS |

## 代码结构

```text
src/main/java/dev/growth/trading/
├── TradingApplication.java
├── common/        ApiResult/BizException/GlobalExceptionHandler/TraceIdFilter/TraceContext
├── domain/        OrderStatus/StockRepository/OrderRepository/OutboxRepository/PaymentRepository/SkuRepository/StockReserveRepository/IdempotentRepository
├── application/   OrderService/PaymentService
└── interfaces/    OrderController/PaymentController
src/main/resources/db/schema.sql   T-P1 建表脚本（MySQL 8.0）
src/test/java/...                  JUnit 5 状态机单测 + 真实 MySQL 集成测试
```

## 运行方式

```powershell
# 需要可连的 MySQL 8 数据库（测试用临时实例 13306）
mvn -o -B -f 10-projects/project-01-trading-platform/pom.xml test
```

生产配置通过环境变量 `DB_URL`/`DB_USER`/`DB_PASSWORD` 覆盖，不提交凭据。

## 当前边界

- 已实现：商品/SKU 最小表、库存条件更新、下单幂等、订单+Outbox 事务、订单状态机、Mock 支付回调、取消释放库存、游标分页。
- 未实现（T-P2/T-P3）：Outbox 投递器/重试/死信、预占超时释放任务、对账脚本、故障注入、压测、限流熔断、可观测性、真实支付。
- 机制正文在 [02](../../02-java-advanced/README.md)/[03](../../03-database-architecture/README.md)/[04](../../04-distributed-system/README.md)，不在此复制。
- 历史草案见 [存档](../../docs/advanced-java/01-高并发电商交易系统.md)，仅参考。
