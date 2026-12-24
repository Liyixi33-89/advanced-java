---
topic-id: project-defense-qa
stage: L-P5
status: draft
target-level: L5
evidence: experiment + theory
env: 三项目实际实现与验证记录
prerequisites:

  - ../README.md
  - ../../10-projects/README.md
updated: 2026-12-24
---

# 项目答辩题：用证据讲清「做了什么、为什么、边界在哪」

> 规则：每题都指向仓库里的验证记录；**机器测试通过 ≠ 个人掌握**（[01-roadmap/assessment-standard.md](../../01-roadmap/assessment-standard.md)）。个人答辩需学习者独立回答并评审。

## 交易项目（T-P1～T-P3）

### Q1：用 3 分钟介绍交易项目做了什么

- 下单链路（校验 → 库存预占 → 订单 + Outbox 同事务）→ 支付回调幂等 → Outbox 投递 Kafka → 预占超时释放 → 对账；限流/熔断/降级；Micrometer 可观测。
- 证据：`10-projects/project-01-trading-platform/verification.md`、TASK/TEST。

### Q2：你怎么保证库存不超卖

- 条件更新（`WHERE stock - reserved >= 1`）原子判断，不靠内存/先查后改；100 并发抢 10 成功 10、超卖 0。
- 证据：T-P1 并发扣减测试。

### Q3：事务边界怎么划？为什么 Outbox 与订单在同一事务

- 订单 + outbox 写入必须原子（否则丢消息）；支付回调与状态变更同事务；Outbox 投递在事务外异步（避免长事务占连接）。
- 证据：T-P2 故障测试；[E16](../../10-projects/project-04-performance-lab/e16-spring-tx/verification.md) 事务传播断言。

### Q4：Kafka 与 Outbox 怎么配合？消费端幂等如何保证

- `OutboxDispatcher` 按状态投递（重试/指数退避/死信 `status=3`）；`OutboxConsumer` 用 `consumed_event` 唯一键去重；`KafkaEventConsumer` 消费真实 Kafka（含畸形记录容错）。
- 证据：T-P2 + T-P3 Kafka 端到端测试、[ADR-004](../../decisions/ADR-004-transaction-consistency.md)/[ADR-008](../../decisions/ADR-008-message-broker-selection.md)。

### Q5：限流怎么做的？集群下怎么保证总额度

- 本地令牌桶 → Redis 固定/滑动窗口（ZSet Lua）→ 集群配额（`ClusterQuotaClient` 每实例独立 TTL key、按活跃实例均分、1s 缓存、Redis 不可达保守回退）。
- 证据：`OrderGuard`、`ClusterQuotaClientTest` 8 项、`ClusterQuotaOrderGuardTest` 2 项、[ADR-009](../../decisions/ADR-009-rate-limit-strategy.md)。

### Q6：性能如何？达标了吗

- 本机微基准 16 并发 200 请求：QPS 133.7、P50 63ms、P95/P99 752ms，**未达标**（目标 P99 < 200ms），且是同机微基准非生产结论；尾部来自排队（连接池/锁/CPU 未细分）。
- 证据：[BENCHMARK.md](../../10-projects/project-01-trading-platform/BENCHMARK.md)。

### Q7：降级开关怎么接配置中心

- `ConfigCenterDegradeClient` 拉 `/api/configs/pull` 的 `degrade.{name}` 写本地开关；定时刷新（`ConfigCenterDegradeJob`，默认关闭）；配置中心不可达保留上次值（fail-safe）。
- 证据：`ConfigCenterDegradeClientTest` 5 项、交易 verification 第四/五轮。

## 调度项目（S-P1～S-P3）

### Q8：选主与租约怎么实现

- etcd Lease + Txn CAS（`create_revision == 0`），`fenceToken = mod_revision`；`LeaderLeaseKeeper` 每 2s `keepAlive` 续约；续约失败 → 失去 Leader。
- 证据：`EtcdLeaderElectorTest`、`EtcdDownAndMetricsTest`、[E14](../../10-projects/project-04-performance-lab/e14-etcd-quorum/verification.md)。

### Q9：旧任期/旧 Worker 的迟到写入怎么拒

- 存储侧 fencing：`FenceStore` 条件更新（旧 token 拒 4001）；`job_execution.attempt` 每次 claim 递增；`report`/`acknowledgeCancel` 校验 `worker_id`。
- 证据：`AttemptFencingTest` 4 项。

### Q10：分片与重平衡

- 一致性哈希（160 虚拟节点 + splitmix64），最小迁移，`assign_version` 递增拒绝旧版本。
- 证据：`ConsistentHashRing`、`Spark3Test`。

### Q11：Cron 调度与 Worker 执行循环

- `CronScheduler.tick`（Leader 驱动、misfire 窗口、幂等）+ `WorkerExecutor`（LOG/FAIL/SLEEP handler，SLEEP 每 50ms 在安全停止点检查取消/超时）；`SchedulerLoopJob` 默认关闭。
- 证据：`CronAndWorkerLoopTest` 10 项、`SchedulerThroughputTest`（200 任务 958ms）。

### Q12：调度还有哪些没做

- 真实网络分区（E14 是单机 3 进程）、真实业务 handler、长时间稳定性、指标未接 Micrometer、外部副作用幂等未验证。

## 配置中心（C-P1～C-P3）

### Q13：配置变更如何通知与防丢

- 长轮询 + 本地事件总线 + Redis Pub/Sub；发布通知在事务提交后（避免读到旧值）；客户端 fail-safe（保留上次正确配置）。
- 证据：配置 verification「当前回归」段、`ConfigCp3StressTest`（200 并发长轮询）。

### Q14：安全与多租户

- Spring Security Basic + BCrypt（外部配置、无默认账号）+ CSRF；`TenantGuard` 按租户成员校验角色；[ADR-010](../../decisions/ADR-010-config-tenant-access.md)。
- 证据：`ConfigSecurityHttpTest`、`ConfigHttpTest`。

### Q15：灰度与分批

- 灰度 ALL/RATIO/IP/TAG；分批按 `clientId` 分桶推进/中止回滚；`ClientInstanceService` 上报与生效验证。
- 证据：`ConfigCp2Test` 6 项、`ConfigCp3MetricsTest` 4 项。

## 通用答辩追问

### Q16：哪个地方最可能出问题

- 交易：热点行锁 + 尾部延迟；调度：单节点 etcd、无真实分区演练；配置：跨实例丢通知后版本追赶、指标未接 Micrometer。

### Q17：如果让你重做，会改什么

- 先做压测基线与瓶颈定位再做优化；补 ArchUnit 约束；配置中心指标接 Micrometer；调度补真实网络分区演练。

### Q18：你怎么保证「不是伪造的」

- 每条结论有 verification.md 原始输出与退出码；局限单独列出；机器 PASS 仅代表资产通过，个人能力需另行评审（[质量 Gate](../../00-governance/quality-gates.md)）。

## 关联

- [交易项目](../../10-projects/project-01-trading-platform/README.md) / [调度项目](../../10-projects/project-02-distributed-scheduler/README.md) / [配置项目](../../10-projects/project-03-config-governance/README.md)
- [架构案例](../../11-architecture-cases/README.md)
