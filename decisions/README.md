# 架构决策记录（ADR）索引

> 唯一决策真源：本目录。模板见 [.ai/templates/adr.md](../.ai/templates/adr.md)。
> 技术决策必须在此留痕：上下文、约束、候选方案、结果、代价、风险、回退、状态。

## 已登记决策

| 编号 | 标题 | 状态 | 说明 |
|---|---|---|---|
| [ADR-001](ADR-001-java-version.md) | Java 版本选择 | accepted（仅试点范围） | JDK 21 用于当前实验室；不绑定所有未来项目 |
| [ADR-002](ADR-002-kafka-research-priority.md) | Kafka 作为消息中间件核心深挖专题 | accepted（学习优先级） | 不代表三大项目已选定 Kafka |
| [ADR-003](ADR-003-junit-test-framework.md) | 引入 JUnit Jupiter 5.12.2 做行为测试 | accepted | Maven Surefire 运行，补充原生脚本 |

## 规则

1. 每个 ADR 必须含：背景、约束/目标、候选方案（≥2）、决策、优势/代价、风险、回退方案、状态、验证证据。
2. 状态：`proposed`（待审）/`accepted`（生效）/`superseded`（被取代，指向新 ADR）/`rejected`（否决）。
3. 改变已有 accepted 决策：新开 ADR 并标注取代关系，不直接改写历史结论。
4. 未实施的技术选型保持 `proposed` 或写入草案，不冒称已验证。
5. 检查器 `tools/knowledge_metrics.py` 和 `tools/check_repository.py` 检查 ADR 存在性、字段与链接。

## 当前缺口

生产组件的最终版本（Spring Boot / Cloud / MySQL / Redis / RocketMQ 等）尚未选型，待 L-P2/L-P3 实施前分别登记 ADR。项目目录 `10-projects/*/README.md` 中的方案只是草案/计划，不是决策通过。
