# 工程治理与技术领导力

> 状态：**正文已建**（8 个专题入口均有 draft 正文，治理规则与检查工具已落地）；个人学习与能力验收仍待完成。

## 定位

从“独立交付模块”升级为“建立工程规范、质量体系与研发效能”。本模块中的治理文件是**仓库规则真源**（[00-governance](../00-governance/README.md)）；本目录只放具体工程实践主题。

## 前置

- [AGENTS.md](../AGENTS.md)与[贡献约定](../CONTRIBUTING.md)
- [版本政策](../00-governance/version-policy.md)
- [代码评审提示词](../.ai/prompts/code-review.md)

## 学习顺序

1. code-quality / code-review：规范与评审机制
2. automated-testing / ci-cd：质量 Gate 自动化
3. docker-kubernetes：交付与环境一致性
4. security：凭据、依赖、数据安全
5. observability 落地（机制在 08，工程化在此）
6. cost-optimization / engineering-efficiency

## 主题索引

| 主题 | 状态 |
|---|---|
| [code-quality](code-quality/code-quality-rules-and-tooling.md) / [code-review](code-review/code-review-mechanism.md) | draft |
| [automated-testing](automated-testing/automated-testing-strategy.md) / [ci-cd](ci-cd/ci-cd-pipeline.md) | draft |
| [docker-kubernetes](docker-kubernetes/docker-kubernetes-basics.md) / [security](security/security-credentials-supply-chain.md) | draft |
| [cost-optimization](cost-optimization/cost-optimization-basics.md) / [engineering-efficiency](engineering-efficiency/engineering-efficiency-practices.md) | draft |

## 本模块 Gate

引用 [质量 Gate](../00-governance/quality-gates.md)。特有验收：规则可被工具检查且有负样本；成本与效能结论有可追溯依据，不用口号代替数据。

## 关联项目

- 治理规则已应用于线程池试点：[验证报告](../10-projects/project-04-performance-lab/thread-pool/verification.md)。

## 目录入口（仅索引）

- [code-quality](code-quality/README.md)
- [automated-testing](automated-testing/README.md)
- [ci-cd](ci-cd/README.md)
- [docker-kubernetes](docker-kubernetes/README.md)
- [security](security/README.md)
- [cost-optimization](cost-optimization/README.md)
- [engineering-efficiency](engineering-efficiency/README.md)
- [code-review](code-review/README.md)
