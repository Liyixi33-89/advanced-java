---
topic-id: system-design-qa
stage: L-P4
status: draft
target-level: L5
evidence: theory + experiment
env: Spring Boot 3.2.5 / MySQL 8.0.45 / Redis 3.0.504 / Kafka 4.1.2 / etcd v3.5.17
prerequisites:

  - ../README.md
  - ../../06-system-architecture/architecture-fundamentals/architecture-fundamentals-quality-attrs.md
updated: 2026-12-24
---

# 系统设计答辩题（以本仓库三项目为素材）

> 规则：设计题回答按「需求与边界 → 规模假设 → 核心架构 → 数据模型 → 一致性 → 故障与降级 → 容量与监控 → 替代方案」组织；数字必须标来源与边界。

## 通用框架

### Q1：拿到一个系统设计题，你的第一步是什么

- 先问边界与规模假设（用户量/QPS/数据量/延迟目标/一致性要求），再定核心组件；不先选技术。
- 依据：`06-system-architecture/architecture-fundamentals/architecture-fundamentals-quality-attrs.md`、`01-roadmap/phase-plan.md`「规模假设未实测写假设示例」。

## 交易/下单系统（有实现）

### Q2：如何防止库存超卖

- 条件更新（`UPDATE stock SET reserved = reserved + 1 WHERE sku_id = ? AND stock - reserved >= 1`）在存储层原子判断，不靠先查后改。
- 证据：交易项目 T-P1 100 并发抢 10 成功 10、超卖 0（真实 MySQL 测试）。
- 替代：悲观锁 `SELECT ... FOR UPDATE`（锁等待/死锁风险，E18）、Redis 原子扣减（高并发但一致性与回补复杂）、分段库存（降低热点行锁）。

### Q3：下单后如何保证「订单写入」与「消息投递」一致

- Outbox 表 + 本地事务同写 + 异步投递器（重试/指数退避/死信）+ 消费端幂等（唯一键）。
- 证据：交易项目 T-P2 故障测试；[ADR-004](../../decisions/ADR-004-transaction-consistency.md)；对比 RocketMQ 事务消息见 [E15](../../10-projects/project-04-performance-lab/e15-rocketmq-transaction/verification.md) 与 [案例](../../11-architecture-cases/distributed-transaction/case-outbox-vs-rocketmq-tx.md)。

### Q4：支付回调重复/乱序怎么处理

- 幂等：回调 ID 唯一键 + 状态机校验（CREATED → PAID 只允许一次）；金额校验；重复回调返回成功但不重复变更状态。
- 证据：交易项目 T-P1 重复回调/金额校验测试。

### Q5：热点 SKU 的高并发怎么处理

- 本地限流 → Redis 固定/滑动窗口 → 集群配额（总配额按实例均分，1s 缓存）→ 条件更新防超卖；极端热点需分段库存（未实现，列为待改进）。
- 证据：`OrderGuard` / `ClusterQuotaClient`（10 项测试）；[ADR-009](../../decisions/ADR-009-rate-limit-strategy.md)。

### Q6：下单接口 P99 怎么定容量

- 先压测基线（本机微基准 QPS 133.7、P50 63ms、P95/P99 752ms，**不是生产结论**）→ 找排队根因（连接池/锁/CPU）→ 优化后回归；容量 = 吞吐上限 × 余量，需独立压测机与长时间稳定性（未做）。
- 证据：[BENCHMARK.md](../../10-projects/project-01-trading-platform/BENCHMARK.md)、[案例](../../11-architecture-cases/high-concurrency/case-trading-hot-stock.md)。

## 调度平台（有实现）

### Q7：为什么用 etcd 而不是数据库做选主

- etcd 提供 Lease（租约自动过期）+ Txn CAS（原子比较写），避免数据库「查-判断-写」竞态；fencing token 用 `mod_revision` 单调递增。
- 证据：调度 `EtcdLeaderElector`、[E14](../../10-projects/project-04-performance-lab/e14-etcd-quorum/verification.md)（3 节点 quorum 语义：2/3 可选举、1/3 不可写）、[ADR-007](../../decisions/ADR-007-scheduler-coordination.md)。

### Q8：旧 Leader 恢复后还在写怎么办

- 存储侧 fencing：`FenceStore.acquire(name, fenceToken, node)` 只在 token 更大（或同 token 同 node）时成功，旧 token 被拒（4001）。
- 证据：调度测试 + [案例](../../11-architecture-cases/high-availability/case-etcd-quorum-and-lease.md)。

### Q9：Worker 宕机后任务怎么重派？旧 Worker 恢复后回报怎么办

- 心跳超时标记离线 → 释放执行回 WAITING + 入重试队列；`attempt` 每次 claim 递增，`report`/`acknowledgeCancel` 校验 `worker_id` 归属，旧 Worker 回报被拒。
- 证据：`AttemptFencingTest` 4 项、`RetryAndShardTest` 5 项。

### Q10：任务分片如何分配与重平衡

- 一致性哈希（160 虚拟节点 + splitmix64 混淆），只迁移必要分片，`assign_version` 递增拒绝旧版本写入。
- 证据：`ConsistentHashRing` + `Spark3Test`。

### Q11：etcd 挂了调度会怎样

- Leader 续约失败（`LeaderLeaseKeeper` 每 2s `keepAlive`）→ 失去 Leader → `CronScheduler` 检查 `holdsLease()` 不再触发新执行。
- 证据：`EtcdDownAndMetricsTest`（租约过期后 `job_execution` 行数为 0）；局限：单节点 etcd，非真实断网。

### Q12：调度触发吞吐与精度怎么保证

- 200 任务一轮 Cron 扫描 958ms、触发 200/200、`planned_fire_time` 秒级精确、同分钟重复扫描幂等、并发触发唯一键去重。
- 证据：`SchedulerThroughputTest`（本机微基准，非容量结论）。

## 配置中心（有实现）

### Q13：配置变更如何实时通知所有客户端

- 长轮询（`DeferredResult` + `CompletableFuture`，不占业务线程）+ 本地事件总线 + Redis Pub/Sub 跨实例广播；Redis 不可达自动降级为仅本地。
- 证据：配置 `LongPollingService`/`ConfigEventBus`/`RedisPubSub`；[C-P3 压测](../../10-projects/project-03-config-governance/verification.md)（200 并发长轮询、线程 6→8 不线性增长、唤醒延迟 247ms）。

### Q14：灰度/分批发布怎么做

- 灰度：ALL/RATIO/IP/TAG + 稳定哈希；分批：按 `clientId` 稳定分桶（`bucket < released` 命中），推进/中止回滚；记录在 `release_record`。
- 证据：配置 `GrayReleaseService`/`BatchReleaseService` + `ConfigCp2Test` 6 项。

### Q15：配置中心如何防止越权改配置

- Spring Security Basic + BCrypt + 外部配置账号（无默认账号、无免认证开关）+ `TenantGuard` 按租户成员校验 OWNER/ADMIN/VIEWER + BINARY 精确比较；POST 需 CSRF。
- 证据：`ConfigSecurity` + `ConfigSecurityHttpTest` + [ADR-010](../../decisions/ADR-010-config-tenant-access.md)。

### Q16：配置中心挂了客户端怎么办

- 客户端保留上次正确配置（fail-safe）；`ConfigCenterDegradeClient` 拉取失败返回 -1 保留旧值；`RedisPubSub` 不可达 `publish` 返回 false 不抛异常。
- 证据：交易 `ConfigCenterDegradeClientTest` 3 项、配置 `ConfigCp3FaultDrillTest` 4 项。

## 答题纪律

- 先给结论再给依据；每个数字说清楚「本机/单机/微基准/未测」。
- 说不出替代方案与代价，等于没设计过（[06-system-architecture](../../06-system-architecture/README.md) 要求）。
- 不要编造事故与性能数字（[00-governance/quality-gates.md](../../00-governance/quality-gates.md)）。

## 关联

- [11-architecture-cases 案例库](../../11-architecture-cases/README.md)
- [三项目索引](../../10-projects/README.md)
