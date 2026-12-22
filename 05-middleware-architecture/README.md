# 中间件架构与选型

> 状态：**正文已建**（rocketmq/kafka/elasticsearch/gateway/nacos/sentinel/middleware-selection 均有正文）；个人学习与能力验收仍待完成。

## 定位

理解中间件的工作机制与适用边界，能做事先选型而不是“哪个流行用哪个”。与 [04-distributed-system](../04-distributed-system/README.md) 的边界：04 讲分布式语义，05 讲具体组件机制与运维成本；消息可靠性语义在 04，RocketMQ/Kafka 实现在 05 并回链 04。

## 前置

- [阶段计划](../01-roadmap/phase-plan.md) L-P2 / L-P3
- [ADR 模板](../.ai/templates/adr.md)：选型必须落 ADR
- [版本政策](../00-governance/version-policy.md)

## 学习顺序

1. RocketMQ / Kafka：存储模型、投递语义、积压与重放
2. Elasticsearch：索引与查询成本
3. Gateway / Nacos / Sentinel：流量与治理入口
4. middleware-selection：按场景、规模、运维能力、成本做选型

## 主题索引

| 主题 | 状态 |
|---|---|
| [rocketmq](rocketmq/rocketmq-storage-delivery.md) / [kafka](kafka/kafka-mechanics.md) | draft |
| [elasticsearch](elasticsearch/elasticsearch-index-query.md) / [gateway](gateway/gateway-architecture.md) | draft |
| [nacos](nacos/nacos-config-listener.md) / [sentinel](sentinel/sentinel-flow-degrade.md) | draft |
| [middleware-selection](middleware-selection/middleware-selection-framework.md) | draft |

## 本模块 Gate

引用 [质量 Gate](../00-governance/quality-gates.md)。特有验收：每个组件给出至少一种替代方案比较、版本与兼容矩阵来源、运维复杂度与成本；不得写“最新稳定”充当版本。

## 关联项目

- [交易项目](../10-projects/project-01-trading-platform/README.md)、[调度平台](../10-projects/project-02-distributed-scheduler/README.md)按需接入中间件，机制正文不重复。

## 目录入口（仅索引）

- [rocketmq](rocketmq/README.md)
- [kafka](kafka/README.md)
- [elasticsearch](elasticsearch/README.md)
- [gateway](gateway/README.md)
- [nacos](nacos/README.md)
- [sentinel](sentinel/README.md)
- [middleware-selection](middleware-selection/README.md)
