---
topic-id: cap-pacelc-consistency
stage: L-P3
status: experimentally-verified
target-level: L4
evidence: theory + experiment（E22 一致性模型）
env: MySQL 8.0.45 三库 + etcd v3.5.17（E22）
prerequisites:

  - ../README.md
  - ../../01-roadmap/phase-plan.md
updated: 2026-12-21
---

# CAP、PACELC 与一致性模型

## 学习目标

能解释 CAP 在分区时的取舍、PACELC 在无分区时的延迟/一致性权衡，能区分强一致、最终一致、因果一致在业务上的含义，并能据此选择方案。

## 前置检查

1. CAP 的三个字母分别是什么？通常说“选两个”是否准确？
2. 网络分区时系统为什么无法同时保证一致性和可用性？
3. PACELC 在 CAP 基础上补充了什么？
4. 线性一致、顺序一致、因果一致、最终一致的区别？
5. 为什么大多数互联网业务选择最终一致？

## 原理与架构

- **CAP**：分区容错（P）是分布式系统必须容忍的；分区发生时只能在一致性（C）与可用性（A）间取舍。说“三选二”是简化，实际是分区时 C/A 取舍。
- **PACELC**：if Partition then A or C, Else Latency or Consistency——无分区时也要在延迟和一致性间权衡。
- **一致性模型**（强→弱）：线性一致 > 顺序一致 > 因果一致 > 最终一致。越强越难实现、延迟越高。
- **BASE**：基本可用、软状态、最终一致，常作为最终一致实践原则。
- **业务映射**：资金/库存核心写多用强一致/事务；通知/索引/统计可最终一致。

```mermaid
flowchart LR
  R[需求: 分区时可用?] -->|是| AP[选择可用: 最终一致/补偿]
  R -->|否| CP[选择一致: 多数派/租约]
```

## 源码定位

理论专题，无源码。相关实现见 [04 distributed-lock/fencing](../distributed-lock/distributed-lock-fencing.md)、[Outbox](../distributed-transaction/outbox-transaction-messages.md)。

## 最小实现

无实验。E11 只演示了旧任期写入被拒（安全性）与幂等重试，不代表 CAP 实验。

## 业务场景

- 适用：服务拆分、选型中间件、跨服务数据一致性设计。
- 不适用：单机单库事务可直接强一致，无需引入分布式权衡。
- 规模：跨区域部署时延迟/一致性冲突更明显。

## 故障与边界

| 情况 | 表现 | 处理 |
|---|---|---|
| 网络分区 | 部分节点不可写或返回旧数据 | 选 CP 停止写/AP 接受最终一致 |
| 副本延迟 | 读到旧值 | 会话一致/读己所写/走主库 |
| 多副本写冲突 | 数据覆盖 | 版本/VClock/冲突策略 |

## 性能

越强的一致需要越多协调/等待，延迟越高；未做对比实验。可参考 PACELC 权衡，不写具体数字。

## 方案权衡

| 方案 | 一致性 | 可用性 | 延迟 | 适用 |
|---|---|---|---|---|
| 单机强一致事务 | 强 | 单点 | 低 | 单库 |
| 多数派共识（Raft/etcd） | 强 | 分区时少数派不可用 | 中 | 协调/选主 |
| 最终一致 + 补偿 | 最终 | 高 | 低 | 业务事件 |
| 读已提交/因果一致 | 中 | 高 | 低 | 多数业务读 |

## 项目映射

- [交易项目](../../10-projects/project-01-trading-platform/README.md) 跨服务一致性方案以最终一致为主，关键数据本地事务强一致。
- [调度项目](../../10-projects/project-02-distributed-scheduler/README.md) Leader 选主偏 CP，分区时停止调度保证安全。

## 验收

- 资产：draft（理论）+ E22 分布式一致性模型实验（PASS）。
- 个人：能针对一个跨服务场景说明 CAP/PACELC 取舍与补偿方案。

## 演进与复盘

E22 已验证（MySQL 三库模拟主+两异步副本 + 真实 etcd）：

- 异步副本水位未同步时读到旧值（主库 v1，副本 null）——异步复制不保证强一致；
- 读己之写：客户端写 v2 后立刻读副本得到 v1（违反），改读主库得到 v2（修复）；
- 单调读：先在副本1看到 v2，再读落后副本2回到 v1（违反），粘性路由到副本1则始终 v2（修复）；
- etcd（Raft）写入后立即读必见新值（线性一致读）。

证据见 [E22 verification](../../10-projects/project-04-performance-lab/e22-consistency-models/verification.md)。
遗留：未验证 etcd 本地读（SerializableSnapshot）与跨节点读、因果一致；副本延迟用版本水位模拟而非真实复制。
