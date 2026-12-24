# 项目一 T-P0～T-P3 · 可执行任务清单

> 状态：**T-P0～T-P2 基础链路有历史验证，T-P3 部分完成**。每项需附验证命令/证据，不能只勾选。

## T-P0（已完成）

- [x] PRD 范围与用户故事（[PRD.md](PRD.md)）
- [x] 架构草案（[ARCH.md](ARCH.md)）
- [x] DB 草案（[DB.md](DB.md)）
- [x] API 草案（[API.md](API.md)）
- [x] ADR-004/005/006（ADR-004/005/006 均已 accepted）
- [x] ADR-006 版本确认（Spring Boot 3.2.5 / JDK 21 / MySQL 8.0.45 / JUnit 5.10.2）
- [x] T-P0 评审记录（随 T-P1/T-P2 实现确认）

## T-P1（已完成，真实 MySQL 11 项测试）

- [x] 工程骨架（Spring Boot 3.2.5、JDK 21、依赖锁定）
- [x] 建表脚本 `src/main/resources/db/schema.sql`（product/sku/stock/order/payment/outbox/idempotent）
- [x] 商品与库存条件更新（防超卖）实现
- [x] 下单链路：校验 → 预占 → 订单+Outbox 本地事务
- [x] 订单状态机（CREATED/PAID/CANCELLED）
- [x] Mock 支付 + 回调幂等（重复/金额校验）
- [x] 订单查询游标分页 + 索引
- [x] 最小测试：并发扣减、重复回调、状态非法、分页
- [ ] Flyway 迁移（当前用 Spring SQL init；Flyway 版本待确认）

## T-P2（已完成，真实 MySQL 8 项新增测试）

- [x] Outbox 投递器（`OutboxDispatcher` + `MessageSink` 抽象）
- [x] 重试与指数退避（`next_retry_at`）、死信 `status=3`
- [x] 消费端幂等（`OutboxConsumer` + `consumed_event` 唯一键）
- [x] 预占超时释放（`StockReserveExpiryService`）
- [x] 对账脚本（`ReconService` → `recon_diff`，重复执行幂等）
- [x] 故障测试：投递失败、投递异常、重复消费、过期释放、已支付不释放、对账差异
- 真实 MQ 接入移至 T-P3；交易项目采用 Kafka，RocketMQ 保留独立机制实验。
- [ ] 定时任务真实调度验证（`OutboxMaintenanceJob` 默认关闭）

## T-P3（部分完成，见 [verification.md](verification.md)）

- [x] 压测脚本与报告（本机真实 HTTP+MySQL 微基准，见 [BENCHMARK.md](BENCHMARK.md)）
- [x] 限流（本地令牌桶 + Redis 集中式固定窗口）、熔断（三态状态机）、降级开关
- [x] 可观测性（内存计数 + Micrometer 桥接 + `/actuator/metrics` + traceId）
- [x] 真实 MQ 接入：Kafka 4.1.2 KRaft（ADR-008）
- [x] KafkaEventConsumer 端到端（Spring 上下文 + 真实 Kafka，消费幂等 + 畸形记录容错）
- [x] Redis 限流滑动窗口（`redis-mode=sliding`，ZSet Lua；固定窗口保留）
- [x] 独立机制实验：[E15 RocketMQ 事务消息](../project-04-performance-lab/e15-rocketmq-transaction/verification.md)、[E13 Kafka 多副本/Broker 宕机](../project-04-performance-lab/e13-kafka-replicas/verification.md)；不是交易端到端故障演练
- [ ] Kafka 消费组重平衡、位点提交异常与业务恢复验证
- [ ] 独立压测机/长时间稳定性/多实例压测未做
- [x] 配置中心自动刷新（`ConfigCenterDegradeJob`，`trading.config-center.refresh-enabled` 开启定时拉取；手动刷新接口保留）
- [x] 集群实例配额接入请求链（`OrderGuard.check()` 先用 `ClusterQuotaClient` 均分总配额；单实例 TTL key + Redis 故障保守回退）
- [x] 集群配额缓存化（`cachedQuota` 默认 1s 同步间隔，请求不每次访问 Redis）
- [ ] 配置中心真实跨项目联调（交易 ↔ 配置中心真进程）
- [ ] Redis 故障时全局上限的压测验证

## T-P4（未开始）

- [ ] 复盘与答辩（学习者证据）

## 明确不做（本阶段）

前端页面、真实支付渠道、搜索推荐、多币种；微服务拆分需 ADR。
