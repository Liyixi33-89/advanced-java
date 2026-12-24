# 项目二 S-P0～S-P4 · 可执行任务清单

> 状态：**S-P1 基础能力有历史验证，S-P2/S-P3 部分完成**。每项需附验证命令/证据，不能只勾选。

## S-P0（已完成）

- [x] PRD（[PRD.md](PRD.md)）
- [x] 架构（[ARCH.md](ARCH.md)）
- [x] DB（[DB.md](DB.md)）
- [x] API（[API.md](API.md)）
- [x] Maven 骨架 `pom.xml`（Spring Boot 3.2.5 基线，沿用 ADR-006，待 S-P1 评审确认）
- [ ] 确认 etcd 生产部署 ADR（历史实验使用 v3.5.17）

## S-P1（部分完成：真实 etcd 已接入，见 [verification.md](verification.md)）

- [x] 任务模型 CRUD（创建/重复拒绝/暂停/列表）
- [x] Leader 选举（etcd Lease + Txn CAS）与租约续期（keepAlive）
- [x] `fence_token` 存储侧条件更新拒绝旧任期（`FenceStore`，4001）
- [x] Worker 注册、心跳、离线检测
- [x] 执行状态机与 `exec_id` 幂等（claim/report 条件更新）
- [x] 最小测试：旧 token 被拒、同一计划分片记录不重复生成、Worker 心跳与离线
- [ ] Cron 触发调度循环（当前手动 trigger）

## S-P2（部分完成，见 [verification.md](verification.md)）

- [x] 执行超时回收（`JobService.reclaimTimeouts` + `POST /api/internal/reclaim`）
- [x] 重试队列 + 指数退避 + 死信（`RetryService`）
- [x] 分片分配（轮询 + `assign_version` 条件更新拒绝旧版本）
- [x] Worker 宕机重派（`reassignOffline`）
- [x] Worker 拉取任务（`claimNextWaiting` + `/api/internal/pull`）
- [x] 最小测试：重试入队/到期领取/达上限死信、离线重派、分片分配与旧版本拒绝、拉取
- [x] Worker 自动执行循环（`WorkerExecutor`）；超时与安全停止点已接线（SLEEP handler 每 50ms 检查取消/超时）
- [x] Cron 调度循环（`CronExpression` + `CronScheduler.tick`，Leader 驱动 + misfire 窗口 + 幂等）
- [x] 调度循环开关（`SchedulerLoopJob`，`scheduler.loop.enabled` 默认关闭）
- [x] 以 attempt 和当前执行者校验回报、取消确认（`AttemptFencingTest` 4 项：attempt 递增/重置、重派后旧 Worker 被拒、非持有者不能确认取消）
- [ ] 验证重派后业务副作用幂等（需要业务侧幂等键配合，代码层未验证）

## S-P3（有组件原型，端到端未闭环）

- [x] 协作取消请求、检查与确认（已接入 `WorkerExecutor` 的 SLEEP handler，安全停止点每 50ms 检查）
- [x] 一致性哈希分片重平衡原型
- [x] [E14](../project-04-performance-lab/e14-etcd-quorum/verification.md) 独立进程启停验证 quorum；不等于网络隔离
- [x] Leader 租约续期循环（`LeaderLeaseKeeper` + `SchedulerLoopJob.leaseTick`）+ 续约失败标记失去 Leader
- [x] etcd 不可用停调度演练（租约过期 → `CronScheduler` 不触发；`EtcdDownAndMetricsTest`）
- [x] 可观测性指标（`SchedulerMetrics` + `GET /api/metrics`：cron/worker/leader 计数）
- [ ] 真实网络分区及少数派停调度、旧任期写拒绝演练
- [x] 触发吞吐/精度/幂等压测（200 任务 958ms、planned_fire_time 秒级精确、并发触发唯一键去重）
- [ ] 长时间稳定性与内存压测

## S-P4（未开始）

- [ ] 复盘与答辩（学习者证据）

## 明确不做

DAG 工作流、自研共识算法、跨机房多活、复杂权限系统。
