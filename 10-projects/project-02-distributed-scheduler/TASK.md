# 项目二 S-P0 · 可执行任务清单

> 状态：**draft**（S-P0 基线已建，S-P1 未开始）。每项需附验证命令/证据，不能只勾选。

## S-P0（已完成）

- [x] PRD（[PRD.md](PRD.md)）
- [x] 架构（[ARCH.md](ARCH.md)）
- [x] DB（[DB.md](DB.md)）
- [x] API（[API.md](API.md)）
- [x] Maven 骨架 `pom.xml`（Spring Boot 3.2.5 基线，沿用 ADR-006，待 S-P1 评审确认）
- [ ] etcd 版本/部署 ADR（未定；本机未安装 etcd）

## S-P1（部分完成：真实 etcd 已接入，见 [verification.md](verification.md)）

- [x] 任务模型 CRUD（创建/重复拒绝/暂停/列表）
- [x] Leader 选举（etcd Lease + Txn CAS）与租约续期（keepAlive）
- [x] `fence_token` 存储侧条件更新拒绝旧任期（`FenceStore`，4001）
- [x] Worker 注册、心跳、离线检测
- [x] 执行状态机与 `exec_id` 幂等（claim/report 条件更新）
- [x] 最小测试：旧 token 被拒、任务只执行一次、Worker 心跳与离线
- [ ] 任务分片分配与 `assign_version`（表已建，分配未实现）
- [ ] Worker 宕机后任务重派（claim 状态机已就绪，重派循环未实现）
- [ ] 双 Leader 网络分区实验（需多节点 etcd 集群，未做）
- [ ] Cron 触发调度循环（当前手动 trigger）

## S-P2（未开始）

- [ ] 执行超时中断（协作式）与调度侧兜底扫描
- [ ] 重试队列 + 指数退避 + 死信
- [ ] 分片重平衡（一致性哈希/最小迁移）
- [ ] 故障注入：Worker 宕机、超时、重复回调

## S-P3（未开始）

- [ ] 压测：触发吞吐/精度/内存
- [ ] etcd 不可用停调度演练
- [ ] 可观测性指标

## S-P4（未开始）

- [ ] 复盘与答辩（学习者证据）

## 明确不做

DAG 工作流、自研共识算法、跨机房多活、复杂权限系统。
