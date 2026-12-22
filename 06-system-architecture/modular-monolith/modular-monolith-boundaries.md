---
topic-id: modular-monolith-boundaries
stage: L-P4
status: draft
target-level: L4
evidence: theory
env: 概念专题；交易项目 T-P1/T-P2 按此架构实现（真实 MySQL 19 项测试）
prerequisites:
  - ../README.md
  - ../ddd/ddd-bounded-context-aggregate.md
  - ../../decisions/ADR-005-project-modular-monolith.md
updated: 2026-12-22
---

# 模块化单体：边界约束与演进路径

## 学习目标

能说明模块化单体与「大泥球单体」「微服务」的区别，能用包/模块边界与依赖规则维持内聚，能判断何时保持单体、何时拆分，并知道拆分时需要哪些前置证据。

## 前置检查

1. 模块化单体与普通分层单体的区别是什么？
2. 如何用编译期/静态检查防止模块间越界引用？
3. 模块内分层（domain/application/interfaces）各自职责？
4. 单体何时该拆微服务？需要哪些证据？
5. 模块化单体最大的风险是什么？如何监控这种风险？

## 原理与架构

- **核心思想**：一个部署单元内按业务能力分模块，模块内部高内聚、模块之间通过明确接口/事件通信；模块边界与限界上下文对齐，将来可沿边界拆分。
- **边界维护**：
  - 包结构即边界（如 `domain`/`application`/`interfaces`/`infrastructure`）；
  - 依赖规则：interfaces → application → domain，domain 不依赖框架/基础设施（依赖倒置）；
  - 用 ArchUnit 等静态测试固化规则；模块间禁止直接访问对方 Repository/内部类。
- **通信**：模块内直接方法调用（本地事务）；跨模块用领域事件/接口（可演进为消息）。
- **与微服务对比**：部署简单、本地事务可靠、调试与测试快、无网络开销；代价是单部署单元、扩缩容粒度粗、团队协作边界靠约定。
- **拆分信号**：独立扩缩容需求、独立发布节奏、团队规模增长、模块间耦合已低；拆分前需有边界证据与 ADR。
- **反模式**：把单体写成无边界分层、跨模块直接查对方表、共享可变 DTO。

```mermaid
flowchart TB
  I[interfaces] --> A[application]
  A --> D[domain]
  A --> INF[infrastructure]
  INF --> D
  D -. 不依赖框架 .-> D
```

## 源码定位

概念 + 交易项目实现；未引入 ArchUnit 等依赖（未安装新依赖）。

## 最小实现

- 交易项目 T-P1/T-P2：`dev.growth.trading.{common,domain,application,interfaces}` 包结构，domain 层为零 Spring 注解的纯领域模型（状态机/仓储接口），application 编排，interfaces 为 Controller。
- ADR-005 已 accepted；证据见 [交易项目验证](../../10-projects/project-01-trading-platform/verification.md) 与 [ADR-005](../../decisions/ADR-005-project-modular-monolith.md)。

## 业务场景

- 适用：早期/中小团队、需要快速验证业务正确性、边界尚未稳定的系统。
- 不适用：需要独立扩缩容与独立发布的成熟大规模系统（评估后拆）。
- 规模：单部署单元受单机资源限制；模块数量增长需边界约束工具。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 模块越界引用 | 演变成大泥球 | 依赖规则 + 静态检查 |
| 跨模块直接查表 | 隐式耦合 | 通过接口/事件 |
| 模块内贫血模型 | 业务逻辑散落 | 领域模型承载状态机 |
| 共享可变 DTO | 修改牵一发动全身 | 各自独立模型 + 转换 |
| 过早拆分 | 分布式复杂度 | 先单体、有证据再拆 |
| 单部署单元故障 | 全站不可用 | 多实例部署 + 快速回滚 |

## 性能

单体本地调用无网络开销；性能瓶颈在 DB/单机资源。交易项目未做压测（T-P3），不写 QPS 结论。

## 方案权衡

| 方案 | 收益 | 代价 | 适用 |
|---|---|---|---|
| 模块化单体（本决策） | 简单部署、本地事务、调试快 | 单部署单元、扩展受限 | 早期/中小团队 |
| 分层单体 | 最简单 | 边界模糊难拆 | 小型项目 |
| 微服务 | 独立部署/扩缩容 | 分布式复杂度/运维成本 | 成熟大规模 |

## 项目映射

- [交易项目](../../10-projects/project-01-trading-platform/README.md)：ADR-005 落地的实现载体。
- [配置项目](../../10-projects/project-03-config-governance/PRD.md)：C-P1 同样以模块化单体起步。

## 验收

- 资产：draft + 交易项目真实实现与 19 项测试证据。
- 个人：能画出模块边界与依赖方向，并说明拆分前置证据。

## 演进与复盘

遗留：未引入静态依赖检查；未做拆分演练；T-P3 压测后再决定是否拆分。
