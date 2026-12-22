# 项目二 S-P0 · 架构设计草案

> 状态：**draft**（未实现、未验证；不冒称可上线）。机制正文链接到 04，不复制。

## 1. 最小架构（S-P1 起点）

```mermaid
flowchart LR
  Client[控制台/API] --> Sched[调度中心实例 1..N]
  Sched -->|选主/租约| Coord[(etcd)]
  Sched --> DB[(MySQL: 任务/执行记录/分片分配/outbox)]
  Sched -->|分片分配/任务下发| Worker[Worker 集群]
  Worker -->|心跳/结果回调| Sched
  Worker --> DB
```

## 2. 模块边界

| 模块 | 职责 | 数据 |
|---|---|---|
| job | 任务定义、Cron、状态 | job |
| election | Leader 选举、租约续期、`fence_token` | 选举状态（etcd）与调度节点表 |
| sharding | 任务分片分配与重平衡 | shard_assignment |
| executor | Worker 注册、心跳、执行器 | worker |
| execution | 执行状态机、超时回收、重试 | job_execution、retry_queue |

## 3. 核心链路（S-P1）

```mermaid
sequenceDiagram
  participant E as etcd
  participant S as 调度中心
  participant DB as MySQL
  participant W as Worker
  S->>E: Campaign(lease) 选主
  E-->>S: 当选 Leader（获得 fence_token）
  S->>DB: 携带 fence_token 写分片分配
  S->>W: 下发任务（exec_id + fence_token）
  W->>DB: 领取执行租约（条件更新）
  W-->>S: 回传结果
  Note over S,E: 租约续期失败/失联 → 停止分发；旧 fence_token 被存储拒绝
```

## 4. 关键决策

- **安全性优先**：Leader 必须持有效租约才能写；旧任期 `fence_token` 在存储侧（DB 条件更新/版本号）拒绝。
- **调度与执行分离**：调度中心可主备切换、Worker 可水平扩缩容。
- **至少一次语义**：任务执行可能重复，必须按 `exec_id` 幂等。

## 5. 部署（计划，未验证）

调度中心 3 实例 + etcd 3 节点（S-P3 才可能多节点）；S-P1 可先单机 etcd 验证选举语义，但**不得**把单机 etcd 当“双 Leader 分区实验通过”。具体版本见 [版本政策](../../00-governance/version-policy.md) 与 S-P1 ADR。

## 6. 边界与风险

- 未做容量评估；压测需实测硬件与负载。
- etcd 不可用时应停止调度，不双写；该行为需在 S-P3 演练验证。

## 7. 关联

[PRD.md](PRD.md)、[DB.md](DB.md)、[API.md](API.md)、[TASK.md](TASK.md)、[04/distributed-system](../../04-distributed-system/README.md)。
