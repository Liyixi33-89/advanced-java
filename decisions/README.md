# 架构决策记录（ADR）索引

> 唯一决策真源：本目录。模板见 [.ai/templates/adr.md](../.ai/templates/adr.md)。
> 技术决策必须在此留痕：上下文、约束、候选方案、结果、代价、风险、回退、状态。

## 已登记决策

| 编号 | 标题 | 状态 | 说明 |
|---|---|---|---|
| [ADR-001](ADR-001-java-version.md) | Java 版本选择 | accepted（仅试点范围） | JDK 21 用于当前实验室；不绑定所有未来项目 |
| [ADR-002](ADR-002-kafka-research-priority.md) | Kafka 作为消息中间件核心深挖专题 | accepted（学习优先级） | 不代表三大项目已选定 Kafka |
| [ADR-003](ADR-003-junit-test-framework.md) | 引入 JUnit Jupiter 5.12.2 做行为测试 | accepted | Maven Surefire 运行，补充原生脚本 |
| [ADR-004](ADR-004-transaction-consistency.md) | 交易项目跨服务一致性方案 | accepted | T-P2 已实现 Outbox 投递/重试/死信/消费幂等/超时释放/对账，真实 MySQL 19 项测试通过 |
| [ADR-005](ADR-005-project-modular-monolith.md) | 交易项目先采用模块化单体 | accepted | T-P1 已按 domain/application/interfaces 落地 |
| [ADR-006](ADR-006-project-tech-stack.md) | 项目实现技术栈基线 | accepted | Spring Boot 3.2.5 / JDK 21 / MySQL 8.0.45 / JUnit 5.10.2，已真实测试 |
| [ADR-007](ADR-007-scheduler-coordination.md) | 调度项目协调服务与租约选型 | accepted | etcd v3.5.17 Lease+Txn CAS 已真实验证；fenceToken=key mod_revision，fence_state 条件更新拒绝旧 token |
| [ADR-008](ADR-008-message-broker-selection.md) | 交易项目真实消息中间件选型 | accepted | Kafka 4.1.2 KRaft 单节点实测：KafkaMessageSink + KafkaEventConsumer，Outbox→Kafka→幂等消费通过 |
| [ADR-009](ADR-009-rate-limit-strategy.md) | 交易项目限流实现策略 | accepted | 本地令牌桶 + Redis Lua 固定窗口集中式限流（不可达降级本地） |
| [ADR-010](ADR-010-config-tenant-access.md) | 配置中心 HTTP 身份与租户授权 | proposed | 默认要求认证，按真实资源租户授权；生产身份服务未选定 |

## 规则

1. 每个 ADR 必须含：背景、约束/目标、候选方案（≥2）、决策、优势/代价、风险、回退方案、状态、验证证据。
2. 状态：`proposed`（待审）/`accepted`（生效）/`superseded`（被取代，指向新 ADR）/`rejected`（否决）。
3. 改变已有 accepted 决策：新开 ADR 并标注取代关系，不直接改写历史结论。
4. 未实施的技术选型保持 `proposed` 或写入草案，不冒称已验证。
5. 检查器 `tools/knowledge_metrics.py` 和 `tools/check_repository.py` 检查 ADR 存在性、字段与链接。

## 当前缺口

交易项目 T-P1 基线已确认（ADR-006）。Redis/RocketMQ/Kafka、调度/配置项目的版本与选型仍待各自实施前登记 ADR；项目目录 `10-projects/*/README.md` 中 T-P2/T-P3 方案仍是计划，不是决策通过。
