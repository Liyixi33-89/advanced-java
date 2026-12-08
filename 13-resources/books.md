# 书籍与阅读顺序

> 资料索引，非学习完成记录。阅读顺序服务于 [阶段计划](../01-roadmap/phase-plan.md)，不要求一次读完。

## L-P1：Java 底层与并发

- 《深入理解 Java 虚拟机》（周志明）—— JVM 内存、GC、类加载；版本以书中对应 JDK 为准，跨版本机制必须重新核对。
- 《Java 并发编程实战》（Brian Goetz 等）—— JMM、安全发布、并发结构。
- 《Effective Java》（Joshua Bloch）—— API 设计与实现习惯。
- 《Java 性能权威指南》（Scott Oaks）—— 性能测量思路；具体参数需按当前 JDK 重新核对。

## L-P2～L-P3：数据与分布式

- 《Designing Data-Intensive Applications》（Martin Kleppmann）—— 数据模型、复制、分区、事务与一致性。
- 《数据库系统概念》—— 事务与索引基础。
- 《数据密集型应用系统设计》中文版对应上书的翻译版本，选其一即可，不重复阅读。

## L-P4～L-P5：架构与稳定性

- 《领域驱动设计》（Eric Evans）与《实现领域驱动设计》—— 限界上下文与建模。
- 《SRE：Google 运维解密》—— SLO、错误预算与故障治理思路。
- 《Release It!》（Michael Nygard）—— 稳定性模式与故障传播。

## 使用规则

读书笔记若进入知识正文，必须按 [文档标准](../00-governance/documentation-standard.md) 标注来源与版本；不要把书里的示例参数直接当生产配置。
