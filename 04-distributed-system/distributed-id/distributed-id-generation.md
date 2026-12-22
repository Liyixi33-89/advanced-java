---
topic-id: distributed-id-generation
stage: L-P3
status: draft
target-level: L4
evidence: theory
env: 概念专题；未做分布式 ID 实验
prerequisites:
  - ../README.md
  - ../../01-roadmap/phase-plan.md
updated: 2026-12-22
---

# 分布式 ID 生成方案与边界

## 学习目标

能对比 UUID、数据库号段、雪花算法（Snowflake）与 Redis INCR 的取舍，能分析时钟回拨、workerId 分配与 ID 暴露信息等风险。

## 前置检查

1. UUID 作为数据库主键有什么性能问题？
2. 雪花算法 64 位如何划分？时钟回拨会发生什么？
3. workerId 怎么分配？冲突会怎样？
4. 号段模式（如美团 Leaf）如何解决 DB 依赖与性能矛盾？
5. 对外暴露自增/时间戳 ID 有什么风险？

## 原理与架构

- **UUID**：本地生成无网络依赖，但无序导致 B+Tree 页分裂、占空间大；可用时间序 UUID（UUIDv7）缓解排序问题。
- **数据库自增/号段**：趋势递增、简单；号段模式每次取一段（step），用双 buffer 预取降低 DB 压力；依赖 DB 可用性。
- **Snowflake**：`1 位符号 + 41 位毫秒时间戳 + 10 位 workerId + 12 位序列号`，本地生成、趋势递增；依赖时间，时钟回拨需拒绝/等待/换位。
- **Redis INCR**：性能好、递增；需持久化与高可用，重启可能重复（RDB/AOF 配置）。
- **安全**：对外暴露 ID 可推算订单量/时间，可加混淆或使用业务编号。

```mermaid
flowchart LR
  A[ID 需求] --> B{是否全局递增?}
  B -->|否| C[UUIDv7/随机]
  B -->|是| D{是否容忍 DB?}
  D -->|可| E[号段模式]
  D -->|否| F[Snowflake/Redis INCR]
```

## 源码定位

概念专题；未核对具体实现源码（如 Leaf、Snowflake 实现）。

## 最小实现

当前无独立实验；交易项目订单号使用 `UUID` 简化（见 [交易项目](../../10-projects/project-01-trading-platform/DB.md)），未做分布式 ID 生成器。

## 业务场景

- 适用：订单号、消息 ID、事件 ID、分库分表分片键。
- 不适用：单机小表可用自增；无全局唯一要求可用 UUID。
- 规模：高 QPS 下号段/Snowflake 更合适；ID 位数影响索引大小。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 时钟回拨 | Snowflake 重复/阻塞 | 拒绝、等待或抛异常 |
| workerId 冲突 | 重复 ID | 中心化分配/心跳续约 |
| DB 不可用 | 号段获取失败 | 双 buffer 预取、本地缓存 |
| Redis 重启 | INCR 重复 | AOF everysec/持久化 |
| 对外暴露 ID | 信息泄露 | 混淆/业务号 |

## 性能

本地生成（Snowflake/UUID）无需网络往返；号段/Redis 需网络。未做 QPS 压测，不写结论。

## 方案权衡

| 方案 | 有序性 | 依赖 | 风险 | 适用 |
|---|---|---|---|---|
| UUIDv7 | 时间有序 | 无 | 需 128 位 | 分布式主键 |
| 号段模式 | 递增 | DB | DB 故障 | 订单/消息 ID |
| Snowflake | 递增 | 时钟+workerId | 时钟回拨 | 高并发 |
| Redis INCR | 递增 | Redis | 持久化/重启 | 中小规模 |

## 项目映射

- [交易项目](../../10-projects/project-01-trading-platform/README.md)：当前订单号用 UUID（简化），后续可替换。
- [调度项目](../../10-projects/project-02-distributed-scheduler/README.md)：`exec_id` 可用业务键+时间生成（规划）。

## 验收

- 资产：draft（理论）。
- 个人：能针对时钟回拨/workerId 冲突设计处理方案并对比四种方案。

## 演进与复盘

遗留：未实现生成器与并发唯一性测试；未做 ID 暴露信息评估。
