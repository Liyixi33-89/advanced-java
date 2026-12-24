---
topic-id: technical-decision-qa
stage: L-P4
status: draft
target-level: L5
evidence: theory + experiment
env: 本仓库 ADR-001～ADR-010
prerequisites:

  - ../README.md
  - ../../06-system-architecture/technical-decision/technical-decision-adr.md
updated: 2026-12-24
---

# 技术决策答辩题：讲清「选项、依据、代价、回退」

> 规则：决策回答必须包含至少两个候选方案、选择依据（可追溯 ADR/实验）、代价与回退路径。本仓库已有 ADR-001～ADR-010 可对照。

## 本仓库已做的关键决策

### Q1：为什么用 JDK 21？（ADR-001）

- 虚拟线程、记录类、ZGC 改进；项目基线 Spring Boot 3.2.5 要求 JDK 17+；选 LTS 21。
- 代价：部分老依赖兼容性需验证（本仓库依赖矩阵已固定）。
- 依据：[ADR-001](../../decisions/ADR-001-java-version.md)。

### Q2：为什么先研究 Kafka？（ADR-002）

- 消息可靠性/副本/积压是分布式基础；E10 积压、E13 多副本两次实验都围绕 Kafka。
- 依据：[ADR-002](../../decisions/ADR-002-kafka-research-priority.md)。

### Q3：为什么选 JUnit Jupiter？（ADR-003）

- Spring Boot Test 默认集成、生态全；不用 TestNG。
- 依据：[ADR-003](../../decisions/ADR-003-junit-test-framework.md)。

### Q4：事务一致性为什么选 Outbox 而不是 2PC / RocketMQ 事务消息？（ADR-004/008）

- Outbox：本地事务 + 至少投递一次 + 消费幂等，可单测；RocketMQ 事务消息 E15 实测可用，但需 NameServer/Broker 运维，且交易链路已接 Kafka（E13 验证 rf=3 语义）。
- 代价：Outbox 有投递延迟窗口、需自维护投递器与重试。
- 依据：[ADR-004](../../decisions/ADR-004-transaction-consistency.md)/[ADR-008](../../decisions/ADR-008-message-broker-selection.md)、[E15](../../10-projects/project-04-performance-lab/e15-rocketmq-transaction/verification.md)、[案例](../../11-architecture-cases/distributed-transaction/case-outbox-vs-rocketmq-tx.md)。

### Q5：为什么三个项目用模块化单体？（ADR-005）

- 单团队、单库、规模小；微服务需要服务发现/网关/分布式事务/链路追踪，成本大于收益；先按模块边界（包 + 表隔离）演进。
- 依据：[ADR-005](../../decisions/ADR-005-project-modular-monolith.md)、[案例](../../11-architecture-cases/architecture-evolution/case-monolith-to-modules.md)。

### Q6：技术栈为什么锁定 Spring Boot 3.2.5 + JDK 21 + MySQL 8.0.45

- 版本矩阵固定以保证可复现；HikariCP 5.0.1、mysql-connector-j 8.3.0、JUnit 5.10.2 与 BOM 对齐。
- 依据：[ADR-006](../../decisions/ADR-006-project-tech-stack.md)。

### Q7：调度为什么选 etcd 而不是 ZooKeeper

- etcd 有 HTTP API（不引客户端依赖）、Lease 自动过期、Txn CAS；ZooKeeper 需维护 ZAB 与临时节点；etcd 单二进制可本地起 3 节点验证 quorum（E14）。
- 代价：etcd 集群运维仍需；单节点测试无法证明网络分区。
- 依据：[ADR-007](../../decisions/ADR-007-scheduler-coordination.md)、[E14](../../10-projects/project-04-performance-lab/e14-etcd-quorum/verification.md)。

### Q8：限流为什么先本地令牌桶再 Redis 固定/滑动窗口再集群配额

- 本地无网络开销但多实例不精确；Redis 固定窗口简单但有临界突刺、滑动窗口更平滑；集群配额（均分总量 + 1s 缓存 + Redis 故障保守回退）解决多实例总量控制与 Redis 依赖问题。
- 依据：[ADR-009](../../decisions/ADR-009-rate-limit-strategy.md)、`ClusterQuotaClientTest`、`ClusterQuotaOrderGuardTest`。

### Q9：配置中心为什么加 HTTP Basic + 租户成员，而不是继续信任请求参数

- 原 `operator`/`tenant` 来自请求，不可作为身份；改为 Spring Security Basic + BCrypt（外部配置、无默认账号）+ `TenantGuard` 按租户成员校验 + CSRF。
- 代价：每次请求 BCrypt 验证有 CPU 成本、无状态会话、跨实例 POST 需要共享会话/粘性路由；不能作为公开生产认证服务。
- 依据：[ADR-010](../../decisions/ADR-010-config-tenant-access.md)、`ConfigSecurityHttpTest`。

## 决策表达模板

```text
背景与约束（规模/一致性/团队）
→ 候选方案（至少 2 个，含排除项与原因）
→ 选择与依据（实验/ADR/成本）
→ 代价与风险（运维/性能/复杂度）
→ 回退路径（如何撤回/切换）
→ 验证（哪条测试/实验证明）
```

## 追问练习

- 「如果团队规模扩大 3 倍、QPS 扩大 10 倍，你还选这个吗？」——要说清何时推翻当前决策（例如拆微服务的前置条件）。
- 「这个决策的最坏后果是什么？」——例如 Outbox 投递延迟窗口、限流 Redis 故障保守回退。
- 「你用什么证据证明它是对的？」——给出 ADR + 实验/测试来源。

## 关联

- [ADR 索引](../../decisions/README.md)
- [06-system-architecture/technical-decision](../../06-system-architecture/technical-decision/technical-decision-adr.md)
