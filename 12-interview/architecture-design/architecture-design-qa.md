---
topic-id: architecture-design-qa
stage: L-P4
status: draft
target-level: L5
evidence: theory + experiment
env: 三项目实际结构（Spring Boot 3.2.5 / JDK 21）
prerequisites:

  - ../README.md
  - ../../06-system-architecture/modular-monolith/modular-monolith-boundaries.md
updated: 2026-12-24
---

# 架构设计答辩题

> 规则：架构题要讲清楚「边界、依赖方向、一致性、演进与回退」；引用真实决策（ADR）而不是泛泛而谈。

## 架构风格与边界

### Q1：为什么三个项目都是单体而不是微服务

- 规模小、单团队；拆微服务需要服务发现、网关、分布式事务、链路追踪，成本大于收益。
- 依据：[ADR-005](../../decisions/ADR-005-project-modular-monolith.md)、[案例：单体到模块化单体](../../11-architecture-cases/architecture-evolution/case-monolith-to-modules.md)、`06-system-architecture/microservices/microservices-split-tradeoffs.md`。

### Q2：模块化单体如何防止模块间耦合

- 分包边界（`application` / `domain` / `interfaces` / `common`）；依赖方向单向；跨模块经接口/事件而非直接访问对方表。
- 当前局限：未加 ArchUnit 约束（列为待改进）。

### Q3：什么情况下你会拆微服务？拆分前要具备什么

- 拆前需要：清晰领域边界 + 契约（API/事件）+ 可观测性（Trace）+ 服务发现 + 独立流水线。
- 当前三项目都不具备这些前提，因此不拆。

## 一致性设计

### Q4：本地事务、Outbox、RocketMQ 事务消息怎么选

- 单库单服务 → 本地事务（`@Transactional`，E16 验证传播语义）；
- 跨服务/跨系统 → Outbox + 幂等消费（当前）或 RocketMQ 事务消息（半消息+回查，E15 实测）；
- 选择依据是可测试性、运维成本：Outbox 可单测且只需 Kafka；RocketMQ 需 NameServer/Broker 运维。
- 依据：[ADR-004](../../decisions/ADR-004-transaction-consistency.md)、[ADR-008](../../decisions/ADR-008-message-broker-selection.md)、[案例](../../11-architecture-cases/distributed-transaction/case-outbox-vs-rocketmq-tx.md)。

### Q5：为什么 Outbox 不是「恰好一次」

- Outbox 保证「本地事务 + 消息至少投递一次」；消费端幂等（唯一键）保证重复消费不重复生效；外部副作用（如支付）需业务幂等键。
- 依据：`04-distributed-system/message-reliability/message-reliability-idempotent-consume.md`、[00-governance/quality-gates.md](../../00-governance/quality-gates.md)「内存 flag 不能保证副作用恰好一次」。

### Q6：跨服务一致性什么时候用 Saga/TCC

- 长事务、多服务、无 2PC 条件时：Saga（正向执行 + 补偿）或 TCC（Try/Confirm/Cancel）；需要补偿幂等与人工兜底。
- 当前仓库：理论覆盖（`04-distributed-system/distributed-transaction/`），**无 Saga/TCC 实现**，不宣称做过。

## 稳定性架构

### Q7：限流、熔断、降级如何分层

- 限流（入口 QPS 保护）+ 熔断（下游失败率保护）+ 降级（开关关闭非核心功能）；交易项目 `OrderGuard` 三层限流 + 熔断器三态 + 降级开关（配置中心定时刷新）。
- 依据：交易 T-P3、[ADR-009](../../decisions/ADR-009-rate-limit-strategy.md)、`08-high-availability/` 各篇。

### Q8：选主与 fencing 的设计要点

- 选主用 Lease + CAS；租约要续约；旧任期写入必须被存储侧拒绝（fencing token），不能只靠内存判断。
- 依据：[E14](../../10-projects/project-04-performance-lab/e14-etcd-quorum/verification.md)、[案例](../../11-architecture-cases/high-availability/case-etcd-quorum-and-lease.md)。

### Q9：配置中心如何设计成「发布安全」

- 版本不可变快照 + 发布后通知（提交后通知，避免读到旧值）+ 灰度/分批 + 中止回滚 + 客户端 fail-safe。
- 依据：配置 C-P1/C-P2、`10-projects/project-03-config-governance/verification.md`。

## 决策与表达

### Q10：讲一个你做过的技术决策（为什么选 A 不选 B）

- 例：Kafka vs RocketMQ（E13/E15 实测对比，选 Kafka + Outbox）；etcd vs ZooKeeper（Adr-007 选 etcd：HTTP API、Lease/Txn 够用、单二进制无 ZooKeeper 依赖）；Redis 限流固定窗口 vs 滑动窗口 vs 集群配额（ADR-009）。
- 依据：[decisions/](../../decisions/README.md) 下 ADR-004～010。

### Q11：架构评审时你最关注哪几个问题

- 一致性边界（能否重复/丢）、故障时的降级路径、容量上限与压测证据、运维成本、替代方案与回退。
- 依据：`06-system-architecture/architecture-fundamentals/architecture-fundamentals-quality-attrs.md`、`.ai/prompts/architecture-review.md`。

## 关联

- [三项目](../../10-projects/README.md)、[ADR 入口](../../decisions/README.md)、[架构案例](../../11-architecture-cases/README.md)
