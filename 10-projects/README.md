# 高级实战项目

> 状态：**实验室已有 E01～E15 历史报告，三个业务项目均有实现和历史测试证据**。历史结果不等于当前提交回归、阶段 Gate 完成或个人验收。一次只推进一个项目闭环。

## 定位

把知识点映射到真实工程问题。项目不是代码堆砌，每个阶段都要按 [学习流程](../00-governance/learning-workflow.md) 留下设计、测试、故障演练与复盘证据。

## 顺序与考察重点

| 顺序 | 项目 | 考察重点 | 状态 |
|---|---|---|---|
| 0 | [性能实验室](project-04-performance-lab/thread-pool/README.md) | 线程池机制、实验设计、断言与验收 | 试点已运行 |
| 1 | [交易项目](project-01-trading-platform/README.md) | 交易一致性、库存治理、性能、分布式事务、高可用 | T-P0～T-P2 基础链路有历史验证；T-P3 有真实 Kafka/Redis 与本机基准，集群治理和容量未闭环 |
| 2 | [调度平台](project-02-distributed-scheduler/README.md) | 分布式协调、Leader 选举、租约、分片、故障恢复 | S-P1 有历史验证；S-P2/S-P3 已有部分组件，自动执行和故障恢复未闭环 |
| 3 | [配置中心](project-03-config-governance/README.md) | 平台化、动态配置、灰度、可观测、多租户 | C-P2 的 HTTP 认证与租户授权已本地回归，交易端只读拉取已联调；并发发布待做；C-P3 未开始 |

> 三个正式项目**不要同时启动**。先完成一个完整闭环，再把暴露的知识缺口反馈到知识库。

## 阶段产物

每个项目阶段可用：`README`、`knowledge`、`architecture`、`implementation`、`test-cases`、`benchmark-report`、`interview-questions`、`retrospective`。不适用的部分写 `N/A + 理由`，不为凑八文件虚造结果。模板见 [.ai/templates](../.ai/templates/README.md)。

## 验收

- [Java CI](../.github/workflows/java-build.yml) 为三个业务项目分别运行 Maven `verify`：都使用 MySQL，交易加 Kafka/Redis，调度加 etcd，配置中心加 Redis。业务项目的 Surefire 报告缺失或有跳过即失败；本机微基准明确排除并记 `NOT_RUN`，不把 CI 当容量验收。
- 首次 [GitHub Actions Java 基线](https://github.com/Liyixi33-89/advanced-java/actions/runs/51283520381)（`dc94e9b`）：[交易 55 项通过](project-01-trading-platform/verification.md)，[配置中心 30 项通过](project-03-config-governance/verification.md)，[调度因新库缺表失败](project-02-distributed-scheduler/verification.md)。调度修复在空库本地回归 21 项通过，远端尚未重跑。
- 项目阶段用 `T-Pn / S-Pn / C-Pn` 标识，不与学习阶段 `L-Pn` 混用。
- 机器检查通过只证明资产通过相应检查；个人能力仍需 [学习者验收](../01-roadmap/assessment-standard.md)。
- 历史手册在 [docs/advanced-java](../docs/advanced-java/README.md)，只作存档，不是本项目实现或验收成果。
