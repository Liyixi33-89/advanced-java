---
adr: ADR-007
status: proposed
date: 2026-12-22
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

## 决策（proposed）

优先 etcd；在 etcd 不可用的学习环境，可先实现数据库租约表的等价逻辑并**明确标注非共识证明**，双 Leader 实验仍以真实 etcd 为准。

## 优势/代价

优势：etcd 语义清晰、可验证。代价：环境准备与运维。

## 风险与回退

风险：无 etcd 环境导致 S-P1 无法完成双 Leader 验证。回退：数据库租约表 + 存储侧 fencing（不能宣称网络分区安全性已证明）。

## 验证

S-P1 需提供：真实 etcd 下双 Leader/分区实验记录（含 `fence_rejected` 计数）、旧 token 写被拒测试。

## 状态

proposed（待 S-P1 开始时确认 etcd 版本并补部署方式）。
