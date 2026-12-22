# redis · 主题入口

> 内容状态：已有正文（draft/experimentally-verified 见各篇 front matter）。学习进度与能力等级仍需个人验收。

## 前置与顺序

先读 [所属模块](../README.md)，按其中学习顺序确认前置；再读 [阶段计划](../../01-roadmap/phase-plan.md)。
本主题执行“前置检查 → 原理/源码 → 最小实验 → 工程应用 → 方案评审 → 能力验收 → 复盘”，一次一个核心问题。

## 当前任务

- [Redis 总览：单线程模型、数据结构与治理边界](redis-overview.md)

按 [知识模板](../../.ai/templates/knowledge.md) 推进学习任务（前置检查 → 原理/源码 → 最小实验 → 工程应用 → 评审 → 验收 → 复盘）；不批量生成材料。

## Gate 与关联

服从 [质量 Gate](../../00-governance/quality-gates.md) 及所属模块特有判据；真实结果记录到 [学习进度](../../01-roadmap/learning-progress.md)，不得自动 completed。
项目实现从 [项目索引](../../10-projects/README.md) 选择；案例和答辩必须引用真实证据，不复制正文或编造经验。

## 子主题

- [cluster-architecture](cluster-architecture/README.md)（[Cluster 架构正文](cluster-architecture/redis-cluster-architecture.md)）
- [cache-consistency](cache-consistency/README.md)（[缓存一致性正文](cache-consistency/cache-penetration-consistency.md)）
- [hotkey-governance](hotkey-governance/README.md)（[热点 Key 正文](hotkey-governance/redis-hotkey-governance.md)）
- [memory-governance](memory-governance/README.md)（[内存治理正文](memory-governance/redis-memory-governance.md)）
