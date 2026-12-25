# 交易项目验证报告

> 状态：**T-P1/T-P2 资产 PASS**（真实 MySQL 测试通过），个人能力待评审。不是压测/高可用/生产验收。

## 当前 CI 基线的本地子集（2026-12-23）

- 在 JDK 21、隔离 MySQL 8.0.45、单节点 Kafka 4.1.2 和本机 Redis 上执行 `mvn -o -B clean verify '-Dtest=*Test,!OrderLoadBenchTest,!TradingMqAndLimitTest#orderGuardUsesRedisQuotaWhenEnabled'`：**54 项通过，0 失败、0 错误、0 跳过**，Surefire 报告检查通过。
- `OrderLoadBenchTest` 是手工微基准，CI 与本地子集均未运行。本地子集也未运行会删除固定业务键的 `orderGuardUsesRedisQuotaWhenEnabled`；`dc94e9b` 的 [GitHub Actions](https://github.com/Liyixi33-89/advanced-java/actions/runs/51283520381) 在独立 Redis 中包含该用例，**55 项通过，0 失败、0 错误、0 跳过**。

## 只读认证迁移回归（2026-12-23）

- `mvn -o -B -f 10-projects/project-01-trading-platform/pom.xml -Dtest=ConfigCenterDegradeClientTest test`：**5 项通过，0 失败、0 错误、0 跳过**。回环 HTTP 测试覆盖 Basic 请求头、查询参数、401/403 保留旧状态、连接失败、禁用、错误配置与不跟随重定向。
- 用交易客户端连接实际配置中心进程及隔离 MySQL：`VIEWER` 拉取返回 200 并应用开关；错误凭据返回 401，非所属租户返回 403，均保留开关并计入失败指标。该联调使用回环 HTTP，不是生产 TLS 验收。
- 上述远端 55 项是迁移前的提交；尚未运行包含本次迁移的远端全量 CI。

## 环境与版本（2026-12-22）

| 项 | 值 |
|---|---|
| JDK | Temurin 21.0.12.1 |
| Maven | 3.9.14 |
| Spring Boot | 3.2.5（parent，本地 m2 已核对） |
| Spring Framework | 6.1.6 |
| MySQL Server | 8.0.45（临时实例 127.0.0.1:13306，datadir 位于 `.session_tmps`，不碰系统服务） |
| MySQL Connector/J | 8.3.0（Boot 管理版本） |
| HikariCP | 5.0.1 |
| JUnit Jupiter | 5.10.2（Boot test 管理） |
| 数据库 | `trading_test`（测试清理后重建数据） |

## 测试命令

```powershell
# 需本地 MySQL 13306 可连（或设置 TEST_DB_URL）

mvn -o -B -f 10-projects/project-01-trading-platform/pom.xml test
```

## T-P1 实现覆盖

- `order`、`order_item`、`stock`、`stock_reserve`、`payment`、`payment_callback_log`、`outbox_event`、`idempotent_record`、`sku`、`product` 表（`src/main/resources/db/schema.sql`）。
- 库存条件更新 `UPDATE stock SET available=available-?, locked=locked+? WHERE sku_id=? AND available>=?`，防超卖。
- 下单：幂等记录 `(biz_type,biz_key)` 唯一索引、SKU 校验、库存预占、订单+Outbox 本地事务、重复 requestId 返回首次订单。
- 订单状态机：`CREATED(10) -> PAID(20) / CANCELLED(90)`；PAID/CANCELLED 终态，非法流转抛 `2002`。
- Mock 支付 + 回调：金额校验、重复回调返回 `DUPLICATE_OK`、状态机前置、库存预占确认、OrderPaid Outbox 事件。
- 取消订单释放库存/预占；游标分页按 `user_id + id`。

## T-P2 实现覆盖（2026-12-22 新增）

- `OutboxDispatcher`：扫描 `status=0` 且 `next_retry_at` 到期的事件，经 `MessageSink` 投递；成功 `status=1`，失败 `retry_count+1` 并按指数退避设置 `next_retry_at`，达到 `maxRetries`（默认 5）进入死信 `status=3`。
- `MessageSink` 抽象 + `LoggingMessageSink` 默认实现；测试用 `FaultyMessageSink` 注入失败/异常。
- `OutboxConsumer`：`consumed_event(event_id)` 唯一键去重，重复消费返回 false、不产生二次 `order_notification`，并标记 Outbox `status=2`（已消费）。
- `StockReserveExpiryService`：扫描 `status=1 且 expire_at < now` 的预占，取消对应 CREATED 订单并释放库存；已支付订单不释放。
- `ReconService`：检查「订单已支付但无成功支付单」「支付成功但订单未支付」「预占过期仍活跃」，写入 `recon_diff`（唯一键防重），重复执行幂等。
- `OutboxMaintenanceJob`：可选定时任务（`trading.jobs.enabled=true` 才启用，默认关闭，避免测试依赖时间）。
- schema 新增 `consumed_event`、`order_notification`、`recon_diff` 三张表。

## 实际结果

```text
Tests run: 3, Failures: 0, Errors: 0, Skipped: 0 -- dev.growth.trading.domain.OrderStatusTest
Tests run: 8, Failures: 0, Errors: 0, Skipped: 0 -- dev.growth.trading.TradingServiceIntegrationTest
Tests run: 8, Failures: 0, Errors: 0, Skipped: 0 -- dev.growth.trading.TradingOutboxFaultTest
Tests run: 19, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

T-P1 集成测试覆盖：100 并发抢 10 库存成功 10；重复下单 requestId 只生成 1 单；支付回调重复 10 次只有 1 次 PAID 且回调日志 10 条；金额不一致拒绝且库存/状态不变；已支付订单不可取消；取消释放库存；库存不足不生成订单；游标分页返回正确条数。

T-P2 故障测试覆盖：Outbox 投递并标记已发送；持续失败 5 次后进入死信且 `status=3`、`retry_count=5`；`MessageSink` 抛异常不导致调度器崩溃；重复消费 10 次只产生 1 条通知；支付回调后 OrderPaid 事件只投递/消费一次；过期预占取消订单、释放库存且二次执行不重复释放；已支付订单过期预占不被释放；对账发现 2 条差异且重复执行幂等。

## 过程中发现并修复的缺陷

1. T-P1：游标分页多取一条（`size+1` 用于判断下一页）后未截断，返回 11 条 → `OrderService.page` 截断后重跑通过。
2. T-P2：`StockReserveRepository.findExpired` 未查询 `order_no` 列，导致 `StockReserveExpiryService` 读 `reserve.get("order_no")` 为 null、过期预占无法取消订单与释放库存 → 补列后测试通过。该缺陷由 T-P2 过期释放测试直接暴露。

## T-P3 实现覆盖（2026-12-22 新增）

- **限流** `common/RateLimiter.java`：按接口名令牌桶（懒填充、可配置 `trading.rate-limit.*`）；下单接口默认 200 permits/s。
- **熔断** `common/CircuitBreaker.java`：三态（CLOSED/OPEN/HALF_OPEN）滑动窗口失败率、OPEN 快速失败、半开有限探测。
- **下单保护** `common/OrderGuard.java`：限流 + 熔断串联，`BizException` 业务拒绝不计入熔断失败，系统异常才记失败。
- **可观测性** `common/MetricsRegistry.java` + `MetricsFilter.java`：请求总数、失败数、限流数、熔断数、延迟分桶（≤5/10/25/50/100/250/500/1000/5000ms/>5000ms）；`/api/metrics`、`/api/health` 暴露快照与熔断状态。
- **错误映射**：`4291` → HTTP 429，`5031` → HTTP 503。
- **压测** `OrderLoadBenchTest`（`-Dbench=true` 才运行，默认跳过）。

## T-P3 测试结果

```text
Tests run: 3  -- OrderStatusTest
Tests run: 3  -- TradingGuardHttpTest（429 限流 + 503 熔断 + /api/metrics /api/health）
Tests run: 11 -- TradingGuardTest（令牌桶/熔断三态/半开探测/指标计数/业务拒绝不误熔断）
Tests run: 8  -- TradingOutboxFaultTest
Tests run: 8  -- TradingServiceIntegrationTest
Tests run: 33, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS

BENCH orderCreate threads=16 requests=200 success=200 failed=0 errorRate=0.00% elapsedMs=1496 qps=133.7 P50=63ms P95=752ms P99=752ms cpu=16 java=21.0.12.1
```

## T-P3 第二轮：真实 MQ / 集中式限流 / 降级开关 / Micrometer（2026-12-22 新增）

- **真实 MQ（Kafka 4.1.2 KRaft，127.0.0.1:9092）**：`KafkaMessageSink`（生产者，acks=all + 幂等 + 同步 ack，失败返回 false 交 Outbox 重试）与 `KafkaEventConsumer`（消费者，手动提交 offset + 幂等消费）；`trading.mq.enabled=true`/`consumer-enabled=true` 启用，默认关闭（走日志实现）。选型见 [ADR-008](../../decisions/ADR-008-message-broker-selection.md)。
- **Redis 集中式限流**：`RedisRateLimiter`（Redis + Lua 固定窗口 `INCR/EXPIRE`，键 `rl:{name}:{epochSecond}`），`trading.rate-limit.redis-enabled=true` 启用；Redis 不可达降级本地令牌桶；`OrderGuard.check` 优先 Redis 配额。见 [ADR-009](../../decisions/ADR-009-rate-limit-strategy.md)。
- **降级开关**：`DegradeSwitch` + `POST /api/degrade` / `GET /api/degrade`；`/api/products/degraded` 演示非核心接口降级返回空列表。
- **Micrometer/Actuator**：`MetricsRegistry` 桥接 Spring Boot 自动配置的 `MeterRegistry`（`Counter` + `trading.latency` Timer 含 P50/P95/P99）；`management.endpoints.web.exposure.include=health,info,metrics`；`/api/metrics` 仍保留内存快照。

## T-P3 第二轮测试结果

```text
Tests run: 3  -- OrderStatusTest
Tests run: 3  -- TradingGuardHttpTest
Tests run: 11 -- TradingGuardTest
Tests run: 8  -- TradingMqAndLimitTest（Kafka 真实投递/消费、Redis 集中式限流共享配额与降级、降级开关、Micrometer 桥接）
Tests run: 8  -- TradingOutboxFaultTest
Tests run: 8  -- TradingServiceIntegrationTest
Tests run: 1  -- OrderLoadBenchTest（-Dbench=true 才运行，默认跳过）
Tests run: 42, Failures: 0, Errors: 0, Skipped: 1
BUILD SUCCESS
```

新增测试覆盖点：真实 Kafka produce 后由 `KafkaConsumer` 消费到事件（eventId/eventType/aggregateId）；Outbox 投递 Kafka 后消费幂等；Redis 同一秒 3 次放行第 4 次拒绝、第二个限流实例共享配额被拒；Redis 不可达降级本地并生效；`OrderGuard` Redis 配额 2/s 时 5 次放行 ≤2；降级开关切换；Micrometer `order.created` 计数与 `trading.latency` Timer 注册。

## T-P3 第三轮 P0（2026-12-22 新增）

### KafkaEventConsumer 端到端（P0-1）

- `trading.mq.consumer-enabled=true` 时 `@ConditionalOnProperty` 装配 `KafkaEventConsumer`；`LoggingMessageSink` 加 `@ConditionalOnProperty(havingValue=false, matchIfMissing=true)`，与 `KafkaMessageSink` 互斥（`trading.mq.enabled=true` 时不再有两个 MessageSink 冲突）。
- `KafkaConsumerEndToEndTest`（Spring 上下文 + 真实 Kafka 9092，`trading.mq.enabled=true, consumer-enabled=true`）4 项：
  1. 上下文装配断言：`KafkaEventConsumer` 存在、`MessageSink` 为 `KafkaMessageSink`；
  2. 真实投递 `trading-events` → 消费线程写入 `order_notification` 且 `consumed_event` 有记录、`consumedCount>=1`；
  3. 重复投递同一 `eventId` → 消费者计为 duplicate、**不产生第二条通知**（消费幂等）；
  4. 畸形记录（非信封 JSON）被跳过且消费线程不崩，后续事件仍被消费。

### Redis 滑动窗口限流（P0-2）

- `RedisRateLimiter` 增加 `redis-mode=sliding`：ZSet 滑动窗口 Lua（`ZREMRANGEBYSCORE 0 now-window` + `ZCARD>=permits` 拒绝 + `ZADD now member` + `PEXPIRE`）；`redis-mode=fixed` 保持原固定窗口。
- 配置 `trading.rate-limit.redis-mode=${RATE_LIMIT_REDIS_MODE:fixed}`。
- `TradingMqAndLimitTest` 新增 2 项（共 11 项）：
  - 固定窗口跨秒边界会双倍放行（firstBatch<=3、firstBatch+secondBatch>3）；
  - 滑动窗口跨秒边界 1 秒内总放行恰为 3（不双倍），窗口过后再次放行。

## 第三轮测试结果

```text
OrderStatusTest 3 | KafkaConsumerEndToEndTest 4 | OrderLoadBenchTest 1 skipped | TradingGuardHttpTest 3
TradingGuardTest 11 | TradingMqAndLimitTest 11 | TradingOutboxFaultTest 8 | TradingServiceIntegrationTest 8
Tests run: 49, Failures: 0, Errors: 0, Skipped: 1
BUILD SUCCESS
```

### 过程发现的问题

- **多 Spring 上下文的 Hikari 连接池耗尽 MySQL**：`application-test.yml` 的 `maximum-pool-size: 32`，新增的端到端测试上下文与原有上下文并发存在时触及 MySQL `max_connections=151` → 报 `Too many connections`。改为 8 后该轮记录 49 项、1 项跳过、无失败。

## 第三轮追加：降级开关接配置中心 + 集群限流（2026-12-22）

- **降级开关接配置中心** `ConfigCenterDegradeClient`：`trading.config-center.enabled=true` 时从配置中心 `/api/configs/pull` 拉取 `degrade.{name}` 键并写入本地 `DegradeSwitch`；配置中心不可达保留上次生效值（fail-safe）；接口 `POST /api/degrade/refresh`、`GET /api/degrade/status`。`ConfigCenterDegradeClientTest` 3 项（JDK HttpServer 模拟配置中心：应用/切换/不可达保留/禁用不调用）。
- **集群限流配额** `ClusterQuotaClient`：Redis `quota:{name}:instances` hash 注册实例，总配额按实例数均分（每实例本地限流配额 = 总配额/实例数）；Redis 不可达回退总配额。`ClusterQuotaClientTest` 4 项（两实例均分、禁用本地、不可达回退、Redis 键校验）。

## 第四轮追加：集群配额接入请求链 + 配置中心定时刷新（2026-12-24）

- **集群配额接入 `OrderGuard.check()`**：开启 `trading.cluster-limit.enabled=true` 时，先用 `ClusterQuotaClient.registerAndGetQuota("order.create", permitsPerSecond)` 取「总配额/活跃实例数」，再按该配额做本地限流；未开启时保持原行为。
- **`ClusterQuotaClient` 改造**：原先共享 Hash `quota:{name}:instances` + 单 key `EXPIRE` 会导致「一个实例续约顺带延长已下线实例」；改为**每实例独立 key** `quota:{name}:inst:{instanceId}`（各自 TTL 30s，SCAN 计数），实例宕机后自动过期、配额自动回收。Redis 不可达时 fail-safe：沿用上次成功配额，从未成功过则按「至少 2 实例」保守取一半，避免每实例拿满总配额导致集群流量放大。
- **配置中心定时刷新** `ConfigCenterDegradeJob`：`trading.config-center.refresh-enabled=true` 时按 `refresh-interval-ms`（默认 10s）定时 `refresh()`；手动 `/api/degrade/refresh` 保留。
- 测试：`ClusterQuotaClientTest` 6 项（两实例均分、禁用本地、保守回退、单实例 key + TTL、实例过期后剩余实例恢复全额）、`ClusterQuotaOrderGuardTest` 2 项（两实例配额减半、集群配额禁用时用本地配额）。交易全量 61 项（0 失败、6 跳过：Kafka 未启动与手动压测）。

## 第五轮追加：集群配额缓存化（2026-12-24）

- `ClusterQuotaClient.cachedQuota(name, totalQuota)`：在 `trading.cluster-limit.sync-interval-ms`（默认 1000ms）内**直接返回缓存的配额，不访问 Redis**；超过间隔才重新同步（注册/续约/SCAN 实例数）。`OrderGuard.check()` 改为调用 `cachedQuota`，避免每次请求 SCAN Redis。
- `forceSync(name, totalQuota)` 供测试/运维强制立即同步；`lastSyncAt()` 暴露上次同步时间。
- 新增 2 项测试：`cachedQuotaAvoidsRedisWithinIntervalThenRefreshes`（间隔内时间戳不变、超间隔重新同步）、`cachedQuotaUpdatesWhenSecondInstanceJoins`（新实例加入后超过间隔能看到配额减半）。
- 集群配额测试 8 → 10 项（`ClusterQuotaClientTest` 8 + `ClusterQuotaOrderGuardTest` 2）。

## 第六轮追加：Prometheus 落地（E26，2026-12-25）

见 [observability/README.md](observability/README.md)。

- 依赖 `io.micrometer:micrometer-registry-prometheus`（BOM 1.12.5）；`application.yml` 暴露 `prometheus` 端点 + 通用标签 `application=trading-platform`。
- 真实启动（18082）后 `/actuator/prometheus` 输出 21481 字节，含 `jvm_memory_used_bytes`、`hikaricp_connections`、`http_server_requests_seconds`、`trading_latency_seconds`、`http_requests_total`、`process_cpu_usage`。
- 真实 Prometheus 2.53.2 抓取：`up{job="trading-platform"}=1`，HikariCP 指标序列 1 条。
- 新增 `PrometheusEndpointTest`（MockMvc，需 `@AutoConfigureObservability`）；`tools/verify-e26-prometheus.ps1` 端到端脚本；`observability/prometheus.yml` + `grafana-dashboard.json`（10 面板）。
- 关键坑：Spring Boot 3 在测试中默认禁用 observability 导出（`management.defaults.metrics.export.enabled=false`）→ 测试必须加 `@AutoConfigureObservability`，否则 `/actuator/prometheus` 404。

## 局限与未完成

- 交易项目仅接入 Kafka；[E13](../project-04-performance-lab/e13-kafka-replicas/verification.md) 和 [E15](../project-04-performance-lab/e15-rocketmq-transaction/verification.md) 是独立机制实验，未覆盖交易链路的故障恢复。
- Prometheus 指标仅暴露与单次抓取验证；未做告警规则、SLO/Error Budget、Grafana 面板真实导入验证。
- 配置/调度项目的指标仍是内存计数（`/api/configs/metrics`、`/api/metrics`），未接 Micrometer/Prometheus。
- `KafkaEventConsumer` 的 `KafkaConsumer` 未做 rebalance 测试（单消费者）；
- Redis 限流已支持固定窗口与 ZSet 滑动窗口；集群配额已接入请求链但仅单进程测试（两实例用两个 `ClusterQuotaClient` 对象模拟）；熔断仍为单实例状态机。
- 降级开关已支持定时刷新，但未做交易 ↔ 配置中心真实进程联调（配置中心需 Basic 认证）。
- 集群配额已缓存化（默认 1s 同步间隔）；配额变化最多滞后一个同步间隔，未做 Redis 故障时的压测验证。
- 已接 Micrometer/Actuator，未验证指标持久化、告警和分布式追踪。
- 压测为本机微基准（同机回环、200 请求），不是生产容量结论。
- 支付回调仅做 Mock 校验，无签名验签；未做真实渠道。
- 购物车接口未实现（表已建）。
- 定时任务默认关闭，未在真实调度中验证时间行为；`ReconService` 依赖 `CURDATE()`，跨天场景未测。

## 关联

[TASK.md](TASK.md)、[TEST.md](TEST.md)、[DB.md](DB.md)、[ARCH.md](ARCH.md)、[ADR-004](../../decisions/ADR-004-transaction-consistency.md)。
