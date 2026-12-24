---
topic-id: case-monolith-to-modules
stage: L-P5
status: draft
target-level: L5
evidence: theory + experiment
env: Spring Boot 3.2.5 / JDK 21 / MySQL 8.0.45
prerequisites:

  - ../README.md
  - ../../06-system-architecture/modular-monolith/modular-monolith-boundaries.md
updated: 2026-12-24
---

# 案例：从单体到模块化单体的演进取舍

> 证据类型：理论 + 三个项目的实际结构（交易/调度/配置）+ ADR-005。**不是**生产重构记录。

## 背景与约束

三个项目（交易、调度、配置）都是 Spring Boot 单体应用，各自有独立 MySQL 库与清晰的包边界（`application` / `domain` / `interfaces` / `common`）。

## 现状与证据

| 项目 | 结构 | 证据 |
|---|---|---|
| 交易 | 单体 + 模块化包；Outbox 投递器/消费者/对账在 `application`；`interfaces` 只有 Controller | `10-projects/project-01-trading-platform` 源码 + T-P1/T-P2 测试 |
| 调度 | 单体；选主/分片/重试/Worker 循环在同一应用 | 调度源码 + 41 项测试 |
| 配置 | 单体；发布/灰度/分批/长轮询在同一应用 | 配置源码 + 40 项测试 |

## 决策：先模块化单体，不拆微服务

依据 [ADR-005](../../decisions/ADR-005-project-modular-monolith.md) 与 [modular-monolith-boundaries.md](../../06-system-architecture/modular-monolith/modular-monolith-boundaries.md)：

- **收益**：单进程部署、无跨服务事务、测试简单（真实 MySQL 即可覆盖全链路）；
- **代价**：模块间调用无网络边界，容易耦合；需要包结构纪律（ArchUnit 约束可补）。
- **为什么不拆微服务**：项目规模小；拆微服务需要服务发现、网关、分布式事务（Saga/TCC）、链路追踪，成本远大于收益（见 `microservices-split-tradeoffs.md`）。

## 演进路径

```mermaid
flowchart LR
  A["模块化单体（当前）"] --> B["按领域拆分（可选）"]
  B --> C["交易 / 调度 / 配置 独立服务"]
  A --> D["先抽共享契约（API/事件）"]
  D --> B
```

- 若未来拆分：先抽契约（API、事件、DTO），再按领域边界拆服务；跨服务一致性从本地事务改为 Outbox/Saga（当前已有 Outbox 基础）。
- 拆分前应具备：可观测性（Trace）、服务发现、网关、独立部署流水线——当前均未实现。

## 复盘

- **做对**：以测试覆盖和正确性为先，不为技术而拆分；三个项目各自独立库避免共享表。
- **遗留**：模块间依赖未做 ArchUnit 约束；无真实多服务部署经验；微服务只停留在理论。
- **可迁移结论**：架构演进按「边界 → 契约 → 拆分」推进，拆分前先有运维与观测基础。

## 关联

- [ADR-005 模块化单体](../../decisions/ADR-005-project-modular-monolith.md)
- [modular-monolith-boundaries.md](../../06-system-architecture/modular-monolith/modular-monolith-boundaries.md)、[microservices-split-tradeoffs.md](../../06-system-architecture/microservices/microservices-split-tradeoffs.md)
