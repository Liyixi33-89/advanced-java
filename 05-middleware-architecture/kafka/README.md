# kafka · 核心深挖入口

> 内容状态：draft（机制正文 [kafka-mechanics.md](kafka-mechanics.md) 已建；E10 仅跑了本机单机分区消费实验，非集群/可靠性/容量验证）。决策见 [ADR-002](../../decisions/ADR-002-kafka-research-priority.md)。

## 前置与顺序

先读 [所属模块](../README.md)，按其中学习顺序确认前置；再读 [阶段计划](../../01-roadmap/phase-plan.md)。
本主题执行“前置检查 → 原理/源码 → 最小实验 → 工程应用 → 方案评审 → 能力验收 → 复盘”，一次一个核心问题。

## 当前任务

- [Kafka 核心机制：从日志到消费者组与治理](kafka-mechanics.md)

按 [知识模板](../../.ai/templates/knowledge.md) 推进学习任务；实验仅 E10（本机单机 3 分区 300 条，单消费者约 11s、3 消费者约 4.2s），不代表集群可靠性或生产容量。

## Gate 与关联

服从 [质量 Gate](../../00-governance/quality-gates.md) 及所属模块特有判据；真实结果记录到 [学习进度](../../01-roadmap/learning-progress.md)，不得自动 completed。
项目实现从 [项目索引](../../10-projects/README.md) 选择；案例和答辩必须引用真实证据，不复制正文或编造经验。
