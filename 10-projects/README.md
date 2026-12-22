# 高级实战项目

> 状态：**实验室 E01～E12 已运行；交易项目 T-P0～T-P2 已实现并通过真实 MySQL 测试，调度/配置项目仅 S-P0/C-P0 草案**。一次只做一个项目的完整闭环，不并行启动。

## 定位

把知识点映射到真实工程问题。项目不是代码堆砌，每个阶段都要按 [学习流程](../00-governance/learning-workflow.md) 留下设计、测试、故障演练与复盘证据。

## 顺序与考察重点

| 顺序 | 项目 | 考察重点 | 状态 |
|---|---|---|---|
| 0 | [性能实验室](project-04-performance-lab/thread-pool/README.md) | 线程池机制、实验设计、断言与验收 | 试点已运行 |
| 1 | [交易项目](project-01-trading-platform/README.md) | 交易一致性、库存治理、性能、分布式事务、高可用 | T-P0/T-P1/T-P2 完成（真实 MySQL 19 项测试），T-P3 未开始 |
| 2 | [调度平台](project-02-distributed-scheduler/README.md) | 分布式协调、Leader 选举、租约、分片、故障恢复 | S-P0 草案已建，S-P1 未开始 |
| 3 | [配置中心](project-03-config-governance/README.md) | 平台化、动态配置、灰度、可观测、多租户 | C-P0 草案已建，C-P1 未开始 |

> 三个正式项目**不要同时启动**。先完成一个完整闭环，再把暴露的知识缺口反馈到知识库。

## 阶段产物

每个项目阶段可用：`README`、`knowledge`、`architecture`、`implementation`、`test-cases`、`benchmark-report`、`interview-questions`、`retrospective`。不适用的部分写 `N/A + 理由`，不为凑八文件虚造结果。模板见 [.ai/templates](../.ai/templates/README.md)。

## 验收

- 项目阶段用 `T-Pn / S-Pn / C-Pn` 标识，不与学习阶段 `L-Pn` 混用。
- 机器检查通过只证明资产通过相应检查；个人能力仍需 [学习者验收](../01-roadmap/assessment-standard.md)。
- 历史手册在 [docs/advanced-java](../docs/advanced-java/README.md)，只作存档，不是本项目实现或验收成果。
