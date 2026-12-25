# 项目二 S-P0/S-P1 验证报告

> 状态：**S-P1～S-P3 部分组件有历史验证**（真实 MySQL 8.0.45 + etcd v3.5.17）；不代表当前提交回归、阶段 Gate 完成或多节点容灾验证。个人能力待评审。

## 当前 CI 基线的本地回归（2026-12-23）

- `dc94e9b` 的 [GitHub Actions](https://github.com/Liyixi33-89/advanced-java/actions/runs/51283520381) 在新库运行 21 项，其中 **19 项报错**：初始化脚本未声明 `fence_state`，清理测试先于旧代码的懒建表。将原有定义移入 `db/schema.sql` 并移除运行时建表后，在启动前确认无表的隔离 MySQL 8.0.45 与独立单节点 etcd v3.5.17 上运行 `mvn -o -B clean verify`：**21 项通过，0 失败、0 错误、0 跳过**，Surefire 报告检查通过。远端修复重跑尚未执行；不代表集群容灾验证。
- 关闭 Spring SQL 初始化的部署，需要先由数据库管理员应用 schema（包含 `fence_state`）；服务不会再自动补建该表。

## 环境

| 项 | 值 |
|---|---|
| JDK | Temurin 21.0.12.1 |
| Maven | 3.9.14 |
| Spring Boot | 3.2.5 |
| MySQL | 8.0.45（临时实例 127.0.0.1:13306，库 `scheduler_test`） |
| etcd | v3.5.17（本机单节点 127.0.0.1:2379，数据目录 `.session_tmps/etcd`，未安装系统服务） |

## 运行命令

```powershell
# 需本地 MySQL 13306 与 etcd 2379 可连

mvn -o -B -f 10-projects/project-02-distributed-scheduler/pom.xml test
```

## S-P1 实现覆盖

- `EtcdLeaderElector`：Lease grant → Txn compare `create_revision==0` 写 leader key → 读回 `mod_revision` 作为 `fenceToken`；`keepAlive` 续约；`resign` 撤销；查询当前 leader 与 fenceToken。仅用 JDK `HttpClient` 调 etcd v3 HTTP 网关，未引入 etcd 客户端依赖。
- `FenceStore`：`fence_state` 表条件更新（`WHERE token < ?`）拒绝旧任期 token。
- `JobService`/`JobRepository`：任务创建（重复拒绝）、暂停、触发（按分片生成执行记录，`uk_job_plan_shard` 唯一键幂等）、claim/report 状态机（重复回报幂等）、超时回收、Worker 心跳与离线检测、旧 fenceToken 拒绝（4001）。
- Controller：`/api/jobs*`、`/api/internal/{heartbeat,claim,report,campaign,leader}`。
- schema：`job`、`job_execution`、`worker`、`shard_assignment`、`scheduler_node`、`retry_queue`、`fence_state`。

## 实际结果

```text
Tests run: 2, Failures: 0, Errors: 0, Skipped: 0 -- dev.growth.scheduler.EtcdLeaderElectorTest
Tests run: 7, Failures: 0, Errors: 0, Skipped: 0 -- dev.growth.scheduler.JobServiceTest
Tests run: 5, Failures: 0, Errors: 0, Skipped: 0 -- dev.growth.scheduler.RetryAndShardTest
Tests run: 14, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

覆盖点：node-A 竞选成功、node-B 在租约期内失败、keepAlive 成功、resign 后释放、旧 fenceToken 被拒、任务重复触发不重复生成、暂停不可触发、claim/report 幂等、超时标记、Worker 离线检测。

## 本轮新增（2026-12-22 第二轮 S-P2）

- **分片分配** `ShardService`：在线 Worker 轮询分配分片（`shard_index % workers`），`assign_version` 单调递增；旧版本写入被条件更新拒绝（fencing）；`POST /api/jobs/{jobKey}/shards/assign`、`GET .../shards`。
- **重试队列与死信** `RetryService`：失败/超时入 `retry_queue`（唯一键 `exec_id+retry_count` 防重），`retry_at` 指数退避；`claimDueRetries` 到期领取并把执行记录置回 WAITING 且 `retry_count+1`；达到 `retry_max` 不再入队 → 执行记录 FAILED（死信 `status=3`）；`GET /api/jobs/{jobKey}/dead-letters`。
- **Worker 宕机重派** `reassignOffline`：心跳超时标记离线，释放其 WAITING/RUNNING 执行回 WAITING 并入重试队列；`POST /api/internal/workers/offline`。
- **Worker 拉取** `pullTask`：`claimNextWaiting` 条件更新领取最早 WAITING 记录；`POST /api/internal/pull`。
- **超时回收接线**：`POST /api/internal/reclaim` 回收 TIMEOUT 并按 `retry_max` 入重试或转死信。
- **缺陷修复**：`RetryService.claimDueRetries` 的 UPDATE 参数个数不匹配（3 个占位符只传 2 个参数）→ 删除多余参数。

## 过程中发现并修复的缺陷

1. **etcd txn 响应无 `mod_revision`**：v3 `/v3/kv/txn` 响应的 `response_put.header` 只有 `revision`，最初读 `mod_revision` 得到 0 → 选举被判定失败。修复：事务成功后用 `/v3/kv/range` 读回 leader key 的 `mod_revision` 作为 `fenceToken`。
2. 测试残留的永不过期 leader key 会阻塞后续竞选 → 测试前清理 leader key 并等待 TTL 过期。

## S-P3 新增（2026-12-22）

- **协作式超时中断** `CooperativeCancelService`：调度侧 `requestCancel` 置 `cancel_requested=1`（不杀线程）；Worker 安全停止点 `shouldStop(execId)` 检查；`acknowledgeCancel` 把 RUNNING 收敛为 CANCELLED(5)；`requestCancelForTimeouts` 按超时批量标记。接口：`POST /api/internal/cancel/{execId}`、`/ack`、`GET /api/internal/cancel/{execId}`。
- **一致性哈希分片重平衡** `ConsistentHashRing`（FNV-1a + splitmix64 混淆、160 虚拟节点）+ `ShardService.rebalance`（只迁移必要分片，写 `assign_version` 递增）：`POST /api/jobs/{jobKey}/shards/rebalance`。
- **etcd quorum 机制实验**：[E14](../project-04-performance-lab/e14-etcd-quorum/verification.md)（单机 3 进程启停；不是网络隔离，也未验证调度服务停写）。

## S-P3 测试结果

```text
Tests run: 2, Failures: 0, Errors: 0, Skipped: 0 -- EtcdLeaderElectorTest
Tests run: 7, Failures: 0, Errors: 0, Skipped: 0 -- JobServiceTest
Tests run: 5, Failures: 0, Errors: 0, Skipped: 0 -- RetryAndShardTest
Tests run: 7, Failures: 0, Errors: 0, Skipped: 0 -- Spark3Test（哈希环稳定性/最小迁移/重平衡/协作取消/超时批量取消）
Tests run: 21, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

## S-P3 attempt 模型与 Worker 归属（2026-12-24）

- `job_execution` 增加 `attempt`（每次 claim 递增，WAITING 时为 0）与 `cancel_requested`（移入 `schema.sql`，去掉运行时 ALTER）。
- `JobService.report(execId, status, errorMsg, workerId)`：传 workerId 时只接受当前持有者；重派后旧 Worker 的迟到回报被拒绝（返回 false，状态保持 RUNNING）。
- `CooperativeCancelService.acknowledgeCancel(execId, workerId)` 同样校验持有者；不传 workerId 保持旧语义兼容。
- 重试回到 WAITING / 宕机重派时重置 `attempt` 与 `cancel_requested`。
- 接口 `POST /api/internal/report` 的 `ReportRequest` 增加可选 `workerId`。
- 新增 `AttemptFencingTest` 4 项：attempt 递增与重置、重派后旧 Worker 回报被拒、非持有者不能确认取消、不传 workerId 兼容。

## S-P3 测试结果（2026-12-24 复核）

```text
Tests run: 4,  Failures: 0, Errors: 0, Skipped: 0 -- AttemptFencingTest
Tests run: 2,  Failures: 0, Errors: 0, Skipped: 0 -- EtcdLeaderElectorTest
Tests run: 7,  Failures: 0, Errors: 0, Skipped: 0 -- JobServiceTest
Tests run: 5,  Failures: 0, Errors: 0, Skipped: 0 -- RetryAndShardTest
Tests run: 7,  Failures: 0, Errors: 0, Skipped: 0 -- Spark3Test
Tests run: 25, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

## S-P3 Cron 调度循环 + Worker 执行循环（2026-12-24）

- **`CronExpression`**（自研轻量解析，无 Quartz 依赖）：5/6 段、`*`、`n`、`a-b`、`a,b,c`、`*/n`、`a-b/n`、Quartz 风格 `?`。
- **`CronScheduler.tick(now)`**：仅 Leader 驱动；按 `cron_expr` 算最近计划时间，超过 `misfire-window-seconds` 不补触发；已生成执行的计划时间幂等跳过；旧任期 token 被 `FenceStore` 拒绝。
- **`WorkerExecutor`**：`pullTask` → 按 `handler_type` 执行（`LOG`/`FAIL`/`SLEEP`）→ 成功/失败/超时/取消收敛；失败入重试队列；`report(..., workerId)` 带持有者校验（重派后旧 Worker 回报被拒）。
- **协作取消真正接入执行循环**：`SLEEP` handler 每 50ms 在安全停止点检查 `shouldStop`，检测到 `cancel_requested=1` 即主动 `acknowledgeCancel`（CANCELED），超过 `timeout_sec` 即按超时收敛。这是「协作式中断」第一次被真实执行循环调用。
- **`SchedulerLoopJob`**（默认关闭，`scheduler.loop.enabled=true` 开启）：`cronTick`（Leader 调度）+ `workerTick`（Worker 拉取执行）。
- **修复 `FenceStore.acquire` 真实缺陷**：原 `token < 新 token` 语义会拒绝「同一 Leader 同一 token 第二次触发」，改为同 token 同 node 视为同一任期允许通过（否则 Leader 一分钟只能触发一次任务）。
- 新增 `CronAndWorkerLoopTest` 10 项：Cron 解析/非法表达式、按分钟触发且幂等、非 Leader 不触发、misfire 窗口、Worker 成功/失败入重试/无任务、SLEEP 协作取消（300ms 后取消 → CANCELED）、SLEEP 超时 → TIMEOUT。

## S-P3 Cron/Worker 循环后的测试结果（2026-12-24）

```text
Tests run: 4,  Failures: 0, Errors: 0, Skipped: 0 -- AttemptFencingTest
Tests run: 10, Failures: 0, Errors: 0, Skipped: 0 -- CronAndWorkerLoopTest
Tests run: 2,  Failures: 0, Errors: 0, Skipped: 0 -- EtcdLeaderElectorTest
Tests run: 7,  Failures: 0, Errors: 0, Skipped: 0 -- JobServiceTest
Tests run: 5,  Failures: 0, Errors: 0, Skipped: 0 -- RetryAndShardTest
Tests run: 7,  Failures: 0, Errors: 0, Skipped: 0 -- Spark3Test
Tests run: 35, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

## S-P3 Leader 租约续期 + etcd 不可用停调度 + 可观测性（2026-12-24）

- **`LeaderLeaseKeeper`**：当前是 Leader 时调 `EtcdLeaderElector.keepAlive()` 续约；续约失败 → 记 `leader.keepalive_failed` 并标记失去 Leader；非 Leader 时自动竞选（`auto-campaign`，成功记 `leader.recampaign`）。`holdsLease()` 在超 TTL 未续约时返回 false。
- **`SchedulerLoopJob.leaseTick()`**：每 2s 续约（`scheduler.loop.lease-interval-ms`）。
- **etcd 不可用停调度**：`CronScheduler.tick` 增加 `holdsLease()` 检查——租约失效（etcd 不可达/续约失败超 TTL）后 `notLeader=true`，不触发任何新执行（`EtcdDownAndMetricsTest` 验证：租约过期后 `job_execution` 行数为 0）。
- **可观测性 `SchedulerMetrics` + `GET /api/metrics`**：`cron.tick/triggered/skipped/not_leader`、`worker.executed/success/failed/canceled/pull_empty/report_rejected`、`leader.keepalive_ok/keepalive_failed/recampaign`。
- 修复：`LeaderLeaseKeeper.nodeId` 与测试竞选节点不一致（测试用硬编码 `"test-node"` 导致 `holdsLease` 判定失败）→ 测试统一用 `leaseKeeper.nodeId()` 并续约一次。
- 新增 `EtcdDownAndMetricsTest` 6 项：续约成功计数、租约过期停调度（不产生执行）、续约后续调度恢复、非 Leader 自动竞选、Worker 结果/空拉取计数、Cron 触发/跳过计数。

## S-P3 测试结果（2026-12-24 最终复核）

```text
Tests run: 4,  Failures: 0, Errors: 0, Skipped: 0 -- AttemptFencingTest
Tests run: 10, Failures: 0, Errors: 0, Skipped: 0 -- CronAndWorkerLoopTest
Tests run: 6,  Failures: 0, Errors: 0, Skipped: 0 -- EtcdDownAndMetricsTest
Tests run: 2,  Failures: 0, Errors: 0, Skipped: 0 -- EtcdLeaderElectorTest
Tests run: 7,  Failures: 0, Errors: 0, Skipped: 0 -- JobServiceTest
Tests run: 5,  Failures: 0, Errors: 0, Skipped: 0 -- RetryAndShardTest
Tests run: 7,  Failures: 0, Errors: 0, Skipped: 0 -- Spark3Test
Tests run: 41, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

## S-P3 触发吞吐与幂等压测（2026-12-24）

- `SchedulerThroughputTest`（真实 MySQL + etcd，进程内微基准，非生产容量结论）：
  - **200 个任务 × 1 分片**：Cron 一轮扫描触发 200/200、耗时 **958ms**、生成 200 条执行记录；
  - 触发精度：`planned_fire_time` 精确到秒（`2026-12-24 12:00:00`）；
  - 同分钟重复扫描：幂等不重复触发（执行记录仍 200）；
  - 并发触发同一任务（8 线程 × 4 分片）：唯一键去重，仅 4 条执行记录。
- 调度全量测试 41 → 43 项。

## E27 指标接 Micrometer + Prometheus（2026-12-25）

- `pom.xml` 增加 `spring-boot-starter-actuator` + `io.micrometer:micrometer-registry-prometheus`（BOM 1.12.5）。
- `application.yml` 暴露 `prometheus` 端点 + 通用标签 `application=distributed-scheduler`。
- `SchedulerMetrics` 桥接 Micrometer：`inc/add` → `Counter`（`cron.triggered` → `cron_triggered_total`、`worker.success` → `worker_success_total` 等）；内存计数与 `/api/metrics` 保留不变。
- 新增 `SchedulerPrometheusEndpointTest`（`@AutoConfigureObservability`）：断言 JVM 指标、`application` 标签、`worker_success_total`、`cron_triggered_total`、`hikaricp_connections`。
- 调度全量 44 项（新增 1 项）。

## 局限（未做）

- 项目测试使用单节点 etcd，未做真实网络分区或双 Leader 演练；etcd 不可用停调度用「租约过期」模拟，不是真实断网。
- Cron 的日与周同时受限按 AND 处理（与 Quartz OR 语义不同）；时区未支持（固定本地时区）。
- Worker 只有 `LOG`/`FAIL`/`SLEEP` 三个演示 handler，无真实业务 handler。
- Worker 归属校验只覆盖 report / acknowledgeCancel；外部副作用不重复需要业务侧幂等键配合，本仓库未验证。
- 指标为内存计数（`/api/metrics`），未接 Micrometer；无告警；压测为 200 任务进程内微基准，非容量结论。
