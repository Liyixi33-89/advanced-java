---
adr: ADR-007
status: accepted
date: 2026-12-22
decided: 2026-12-22
deciders: learning-maintainer
scope: project-02-distributed-scheduler S-P1
---

# ADR-007 · 调度项目协调服务与租约选型（etcd 优先）

## 上下文

调度项目需要 Leader 选举、租约续期与旧任期隔离。当前本机未安装 etcd，需确定选型与实现路径。

## 约束与目标

- 选主需基于共识/租约，不能只用单机内存标志。
- 旧 Leader 失效后必须停止写，旧 `fence_token` 在存储侧被拒绝。
- 可离线构建；不安装未评审的依赖。

## 候选方案

| 方案 | 收益 | 代价 | 风险 |
|---|---|---|---|
| etcd Lease + Campaign（本决策倾向） | 原生租约/Campaign、Watch | 需安装/运行 etcd | 环境缺失时无法完成双 Leader 实验 |
| ZooKeeper 临时顺序节点 | 生态成熟 | 需 JVM/客户端依赖 | 依赖较多 |
| 数据库行锁/租约表 | 无额外组件、可离线测试 | 需自建续期与失效检测 | 并发正确性需严格验证 |

## 决策（accepted）

采用 **etcd Lease + KV Txn（CAS）** 实现 Leader 选举：`campaign` 先 grant lease，再用事务 compare `create_revision==0` 写入 leader key；成功返回 `fenceToken = mod_revision`（单调递增）；`keepAlive` 续约，`resign` 撤销租约释放 key。存储侧 fencing 由 `fence_state` 表的条件更新（`WHERE token < ?`）兜底。

## 优势/代价

优势：etcd 语义清晰、可验证。代价：环境准备与运维。

## 风险与回退

风险：无 etcd 环境导致 S-P1 无法完成双 Leader 验证。回退：数据库租约表 + 存储侧 fencing（不能宣称网络分区安全性已证明）。

## 验证

S-P1 已用真实 etcd v3.5.17（本机 127.0.0.1:2379，数据目录 `.session_tmps`，不安装系统服务）验证：

- `EtcdLeaderElectorTest` 2 项通过：node-A 竞选成功、node-B 在 node-A 持有租约期间竞选失败（0）、`keepAlive` 成功、`resign` 后释放；旧 fenceToken 被 `fence_state` 条件更新拒绝。
- 发现并修复缺陷：etcd v3 txn 响应 header 只返回 `revision` 不返回 `mod_revision`，最初读 `mod_revision=0` 导致选举被误判失败 → 改为事务成功后 range 读回 leader key 的 `mod_revision` 作为 fenceToken。
- `JobServiceTest` 7 项通过：任务创建/重复拒绝、触发按分片生成执行记录且幂等、暂停不可触发、旧 fenceToken 拒绝、claim/report 状态机幂等、超时回收、Worker 心跳与离线检测。

## 状态

accepted（2026-12-22，真实 etcd v3.5.17 验证后确认；双 Leader 网络分区演练仍需多节点 etcd 集群，未做）。
