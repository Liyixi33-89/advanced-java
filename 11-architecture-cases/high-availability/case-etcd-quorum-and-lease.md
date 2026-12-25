---
topic-id: case-etcd-quorum-and-lease
stage: L-P5
status: draft
target-level: L5
evidence: experiment + theory
env: etcd v3.5.17（3 节点单机进程）/ JDK 21 / MySQL 8.0.45
prerequisites:

  - ../README.md
  - ../../04-distributed-system/distributed-coordination/leader-election-lease.md
updated: 2026-12-24
---

# 案例：调度平台的 quorum、租约与旧任期拒绝

> 证据类型：实验（E14 3 节点 etcd quorum、调度项目 S-P1～S-P3 真实 etcd/MySQL 测试）。**不是**真实网络分区演练。

## 背景与约束

分布式调度项目（`10-projects/project-02-distributed-scheduler`）需要：同一时刻只有一个 Leader 触发调度；Worker 宕机后任务能重派；旧 Leader/旧 Worker 的迟到写入被拒绝。

## 证据来源

| 结论 | 证据 | 类型 |
|---|---|---|
| 3 节点 etcd：3/3 可选举（token=2）；kill 1 个仍可选举（token=4）；kill 2 个失去 quorum campaign 返回 0；重启后恢复（token=6） | E14 5 条断言 | 实验（单机 3 进程，非真实网络隔离） |
| Leader 用 etcd Lease + Txn CAS 竞选，`fenceToken = mod_revision`（单调递增） | `EtcdLeaderElector` + `EtcdLeaderElectorTest` | 实验（真实 etcd） |
| 旧 `fence_token` 写入被存储侧拒绝（4001） | `FenceStore` + 测试 | 实验（真实 MySQL） |
| Leader 续约失败（etcd 不可用/租约过期）→ Cron 停调度，不产生执行 | `LeaderLeaseKeeper` + `EtcdDownAndMetricsTest` | 实验（租约过期模拟） |
| 重派后旧 Worker 回报被拒（`attempt` + worker 归属校验） | `AttemptFencingTest` 4 项 | 实验（真实 MySQL） |
| 分片一致性哈希重平衡最小迁移 | `Spark3Test`（`ConsistentHashRing`） | 实验 |
| 200 任务 Cron 一轮扫描 958ms、触发 200/200、并发触发唯一键去重 | `SchedulerThroughputTest` | 实验（本机微基准） |

## 机制与决策

```mermaid
sequenceDiagram
  participant L as Leader(node-A)
  participant E as etcd(3 节点)
  participant DB as MySQL
  L->>E: Lease grant + Txn CAS 写 leader key
  E-->>L: 成功, fenceToken=mod_revision
  loop 每 2s
    L->>E: keepAlive 续约
  end
  Note over E: etcd 不可用/续约失败 -> 租约过期
  L->>DB: 触发写入前校验 fence_token（FenceStore.acquire）
  Note over L: 旧 token 被 DB 条件更新拒绝(4001)
```

- **选主**：etcd Lease + Txn CAS（`create_revision == 0`），`fenceToken = mod_revision`（单调递增，随每次写入变）。
- **续约**：`LeaderLeaseKeeper` 每 2s `keepAlive()`；失败 → 失去 Leader；`holdsLease()` 超 TTL 视为失效，`CronScheduler` 停止调度。
- **旧任期拒绝**：`FenceStore.acquire(name, token, node)` 只在 `token < 新 token` 或「同 token 同 node（同一任期）」时成功；旧 token 拒绝（4001）。
- **Attempt**：`job_execution.attempt` 每次 claim 递增；report/acknowledgeCancel 校验 `worker_id` 归属，重派后旧 Worker 迟到回报被拒。
- **分片重平衡**：一致性哈希（160 虚拟节点 + splitmix64 混淆）只迁移必要分片，`assign_version` 递增。

## 结果与代价

- **收益**：选主 + 续约 + 旧任期拒绝形成闭环；etcd 不可用能停调度；任务重派后旧结果被拒。
- **代价**：
  - 测试均为单节点 etcd，「租约过期」是模拟而非真实网络分区；
  - 无真实 Worker 业务 handler（只有 LOG/FAIL/SLEEP）；
  - 旧任期的外部业务副作用幂等需业务侧幂等键配合，代码层未验证；
  - 压测为 200 任务进程内微基准，非容量结论。

## 替代方案与权衡

| 方案 | 收益 | 代价 | 适用 |
|---|---|---|---|
| etcd Lease + FenceStore（本文） | 强一致、有 fencing | 需运维 etcd；单点测试 | 中小规模调度 |
| ZooKeeper | 成熟、临时节点 | 需运维 ZK；ZAB | 传统体系 |
| 数据库锁/租赁表 | 无额外组件 | DB 压力、需自实现 fencing | 简单场景 |
| 无选主（单实例） | 简单 | 无高可用 | 非关键任务 |

## 复盘

- **做对**：存储侧 fencing 而非内存判断；租约续期与停调度闭环；attempt + worker 归属细化旧结果拒绝。
- **待改进**：真实网络分区（iptables/网络隔离）演练；多节点 etcd 集群下的双 Leader 演练；Worker 业务 handler。
- **可迁移结论**：选主 ≠ 安全，安全边界在存储侧条件更新（fencing token）。

## 补充证据：真实网络分区（E24，2026-12-25）

E14 用「kill 进程」模拟节点不可用；E24 在 WSL2 内用 **iptables 阻断端口**（节点进程仍活）做真实网络分区：

| 结果 | 证据 |
|---|---|
| 被隔离 node1 无法竞选/写入（token=0） | E24 `isolatedNodeCannotCampaign` |
| 租约 TTL 到期后多数派 node2 重新竞选成功（tokenB=4 > tokenA=2） | `majorityReelectsAfterLeaseExpiry` |
| 再隔离 node2 → 1/3 少数派不可写 | `minorityNodeCannotCampaign` |
| 解除分区 → 恢复 3/3 → 再次竞选成功（token=6） | `quorumRestored` |
| 无 quorum 时 etcd 自身 `/health` 也报不健康 | 观测注意点 |

结论：网络分区不等于进程宕机，**租约 + 多数派 + 存储侧 fencing** 是安全边界；调度侧 `LeaderLeaseKeeper` + `holdsLease()` 停调度正基于此。

## 关联

- [E14 etcd quorum](../../10-projects/project-04-performance-lab/e14-etcd-quorum/verification.md)、[E24 真实网络分区](../../10-projects/project-04-performance-lab/e24-etcd-network-partition/verification.md)
- [调度项目](../../10-projects/project-02-distributed-scheduler/README.md)、[ADR-007](../../decisions/ADR-007-scheduler-coordination.md)
