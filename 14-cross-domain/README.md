# 跨领域专题（Cross-Domain）

> 高级工程师解决的是跨领域工程问题。现有 `02～09` 按技术领域组织知识；本目录只收录跨边界、面向治理的系统性专题，不复制各域正文。
> 优先级由用户明确要求：API 契约治理、数据一致性、可观测性、生产事故管理优先。以下 4 篇正文已建立为 `draft`，不代表已验证或生产经验。

## 索引

| 专题 | 解决的问题 | 状态 | 入口 |
|---|---|---|---|
| API 与契约治理 | 接口兼容、版本演进、幂等 | draft | [api-contract-governance.md](api-contract-governance.md) |
| 数据一致性治理 | 跨数据库、缓存与消息的一致性 | draft | [data-consistency-governance.md](data-consistency-governance.md) |
| 可观测性体系 | Metrics/Logs/Traces/Profiling | draft | [observability-system.md](observability-system.md) |
| 生产事故管理 | 分级、止损、恢复、复盘 | draft | [production-incident-management.md](production-incident-management.md) |
| 安全架构 | 认证、授权、密钥、数据安全 | planned | 待补 |
| 数据生命周期 | 归档、清理、备份、恢复 | planned | 待补 |
| 系统容量模型 | 资源预算、容量水位、扩容策略 | planned | 待补 |
| 技术决策管理 | ADR、RFC、技术债、架构演进 | planned | 指向 [decisions](../decisions/README.md) |
| 团队工程实践 | Code Review、规范、知识传承 | planned | 待补 |

## 与现有模块边界

- 一致性语义在 `04-distributed-system`，存储内核在 `03-database-architecture`，跨数据库/缓存/消息的统一治理方案在本目录。
- 可观测组件在 `05-middleware-architecture`，稳定性策略在 `08-high-availability`，指标体系与落地在本目录。
- 决策记录的唯一真源在 `decisions/`，本目录只给方法链接。

## 验收

按 [质量 Gate](../00-governance/quality-gates.md) 与 [文档标准](../00-governance/documentation-standard.md)。每篇需有前置、原理/架构、边界、替代方案、故障、性能限制、项目映射、验收与复盘；未实测处标 `未实测/待补实验`。
