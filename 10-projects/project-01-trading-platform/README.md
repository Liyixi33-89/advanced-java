# 项目一：高并发电商交易系统

> 状态：**T-P0～T-P2 基础链路有历史验证；T-P3 已实现部分治理功能，尚未闭环**。真实 MySQL/Kafka/Redis 和本机微基准见 [验证记录](verification.md)，不是当前提交全量回归或生产容量结论。

## 产物索引

| 产物 | 文件 | 状态 |
|---|---|---|
| PRD | [PRD.md](PRD.md) | T-P0/T-P1/T-P2 已落地 |
| 架构 | [ARCH.md](ARCH.md) | 模块化单体 |
| 数据库 | [DB.md](DB.md) + `src/main/resources/db/schema.sql` | T-P1/T-P2 表已建 |
| API | [API.md](API.md) + `interfaces/` | T-P1 最小接口已实现 |
| ADR | [ADR-004](../../decisions/ADR-004-transaction-consistency.md)、[ADR-005](../../decisions/ADR-005-project-modular-monolith.md)、[ADR-006](../../decisions/ADR-006-project-tech-stack.md)、[ADR-008](../../decisions/ADR-008-message-broker-selection.md)、[ADR-009](../../decisions/ADR-009-rate-limit-strategy.md) | 均已 accepted |
| TASK | [TASK.md](TASK.md) | T-P3 部分完成 |
| TEST | [TEST.md](TEST.md) + `src/test/` | 运行范围和历史结果见验证记录 |
| BENCHMARK | [BENCHMARK.md](BENCHMARK.md) | 本机微基准；容量未验证 |
| DEPLOY | [DEPLOY.md](DEPLOY.md) | 计划 |
| RETRO | [RETRO.md](RETRO.md) | T-P0～T-P2 复盘 |
| 验证 | [verification.md](verification.md) | 分轮历史记录（含 Kafka/Redis 实测与跳过项） |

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

### 配置中心只读拉取

默认关闭。按[配置中心 API](../project-03-config-governance/API.md)创建专用账号，并在目标 `CONFIG_CENTER_TENANT` 授予 `VIEWER`；用外置配置提供 `CONFIG_CENTER_USERNAME`、`CONFIG_CENTER_PASSWORD`，设置 `CONFIG_CENTER_URL` 后再启用 `CONFIG_CENTER_ENABLED=true`。非回环地址必须使用受信任的 HTTPS；HTTP 仅允许 `127.0.0.1` 或 `[::1]`，不跟随重定向。

客户端只调用 `GET /api/configs/pull`，无需 CSRF 令牌。启用时缺凭据或 URL 不合规会使应用启动失败；请求返回 401/403 或配置中心不可达时，保留进程内最后一次成功的降级值并累计失败指标。进程重启不会恢复该值；本轮不引入定时刷新、写入或长轮询。

## 当前边界

- 已实现：商品/SKU 最小表、库存条件更新、下单幂等、订单+Outbox 事务、订单状态机、Mock 支付回调、取消释放库存、游标分页、Outbox 投递/重试/死信、消费端幂等、预占超时释放、对账。
- T-P3 已有 Kafka 接入、Redis 请求级限流、熔断降级、Micrometer 和本机微基准。实例配额未接入请求链，配置中心刷新为手动触发，集群故障与生产容量未验证。
- 未实现：真实支付渠道、Flyway 迁移（当前 Spring SQL init）。
- 机制正文在 [02](../../02-java-advanced/README.md)/[03](../../03-database-architecture/README.md)/[04](../../04-distributed-system/README.md)，不在此复制。
