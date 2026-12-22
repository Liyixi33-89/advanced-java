---
topic-id: leader-election-lease
stage: L-P3
status: draft
target-level: L4
evidence: theory
env: 概念专题；未做 etcd/ZK 选举实验
prerequisites:
  - ../README.md
  - ../distributed-lock/distributed-lock-fencing.md
updated: 2026-12-22
---

# Leader 选举与租约

## 学习目标

能解释 Leader 选举的必要性、租约续期与失联判定、脑裂风险，以及为什么租约到期必须停止写操作。

## 前置检查

1. 为什么多实例调度需要 Leader？
2. etcd 的 Lease + Campaign 如何实现选主？
3. 租约 TTL 与续期间隔如何配比？
4. 网络分区时旧 Leader 为什么必须停止分发？
5. Fencing Token 与 Leader 选举是什么关系？

## 原理与架构

- **必要性**：多实例同时分发任务会重复执行；选唯一 Leader 负责分发。
- **etcd**：`Lease` 有 TTL，`Campaign` 在 prefix 下创建带 lease 的 key，key 最小（或 revision 最小）者当选；lease 过期 key 删除，触发重新选举。
- **续期**：客户端定期 KeepAlive（间隔约为 TTL 的 1/3），续期失败/超时即认为可能失去 Leader → 停止写。
- **脑裂**：网络分区时旧 Leader 与 etcd 失联但进程仍活，若继续写会双写；必须依赖租约失效停止 + 存储侧 fencing token 拒绝旧任期。
- **安全性优先**：etcd 集群多数派不可用时无法选举，应停止调度而不是双活。

```mermaid
sequenceDiagram
  participant L as Leader
  participant E as etcd
  participant F as Follower
  L->>E: Campaign(lease)
  E-->>L: 当选
  loop 约 TTL/3
    L->>E: KeepAlive
  end
  Note over L,E: 网络分区/续期失败
  L->>L: 停止写（可能已不是 Leader）
  F->>E: Campaign 重新选举
```

## 源码定位

本轮未核对 etcd/ZooKeeper 源码；以官方 Lease/Campaign 文档为准（未联网逐条核对）。

## 最小实现

当前无 etcd 实验；相关单 JVM 模型见 [E11](../../10-projects/project-04-performance-lab/e11-distributed-faults/README.md)（仅演示旧 token 被拒与幂等，不代表选举）。

## 业务场景

- 适用：定时任务调度、集群内唯一协调、分片分配。
- 不适用：无状态无协调需求的服务（不需 Leader）。
- 规模：租约 TTL 需大于 GC 停顿/网络抖动，否则频繁切换。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 续期失败未停写 | 双 Leader 双写 | 租约失效立即停止 + fencing |
| GC 停顿超过 TTL | 恢复后旧 Leader 仍写 | 存储侧拒绝旧 token |
| etcd 多数派故障 | 无法选主 | 停止调度，等待恢复 |
| 选举频繁抖动 | 任务不稳定 | 调整 TTL/网络/资源 |

## 性能

选主/心跳有网络与延迟成本；未实测。

## 方案权衡

| 方案 | 安全性 | 复杂度 | 适用 |
|---|---|---|---|
| etcd Lease/Campaign | 高 | 中 | 选主/协调 |
| ZooKeeper 临时节点 | 高 | 中 | 传统生态 |
| 数据库行锁选主 | 中 | 低 | 小规模 |

## 项目映射

- [调度项目](../../10-projects/project-02-distributed-scheduler/README.md) 是选举/租约/fencing 的唯一实现载体（尚未实现）。
- [交易项目](../../10-projects/project-01-trading-platform/README.md) 不依赖 Leader 选举。

## 验收

- 资产：draft（理论）；E11 仅单 JVM 模型。
- 个人：能画选举/租约/停写流程，并解释脑裂下的安全策略。

## 演进与复盘

遗留：需在真实 etcd 上做双 Leader 实验；选型与版本未定。
