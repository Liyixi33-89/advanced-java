---
topic-id: technical-decision-adr
stage: L-P4
status: draft
target-level: L5
evidence: theory
env: 概念专题；仓库已有 ADR-001～007 实践
prerequisites:
  - ../README.md
  - ../../decisions/README.md
  - ../../.ai/templates/adr.md
updated: 2026-12-22
---

# 技术决策：ADR、权衡与可追溯

## 学习目标

能写出包含上下文、约束、候选方案、决策、后果、风险与回退的 ADR，能区分可逆与不可逆决策（单向门/双向门），能基于成本/收益/风险做选型而不是追新，能说明决策复核与失效条件。

## 前置检查

1. 一个合格的 ADR 应包含哪些部分？
2. 「单向门」与「双向门」决策的区别？决策速度应如何不同？
3. 为什么 ADR 必须记录备选方案与放弃理由？
4. 选型的硬性依据有哪些？（版本、兼容、许可、运维能力、成本）
5. 决策的失效条件（何时重新评估）如何写？

## 原理与架构

- **ADR 结构**：标题/状态（proposed/accepted/superseded/deprecated）、上下文、约束与目标、候选方案对比（收益/代价/风险）、决策、后果（优势/代价）、风险与回退、验证、状态与日期。
- **单向门 vs 双向门**：不可逆/高成本回退（数据库选型、协议、数据模型）需慢而充分；可逆（库、框架小版本）可快速试错。
- **选型维度**：业务匹配、成熟度与版本、社区/生态、团队能力、运维复杂度、成本、许可、迁移与回退成本。
- **验证驱动**：决策后用最小实验/测试验证（如 ADR-006 版本经真实测试；ADR-004 经 T-P2 验证）。
- **记录与索引**：`decisions/README.md` 维护状态；被推翻的 ADR 标 superseded 并链接新 ADR，不删除历史。
- **反模式**：拍脑袋选型、只写结论不写备选、不写失效条件、用「业界都在用」当论据。

```mermaid
flowchart LR
  P[问题/上下文] --> O[候选方案对比]
  O --> D[决策 ADR]
  D --> V[实验/测试验证]
  V -->|推翻| N[新 ADR superseded]
  V -->|确认| A[accepted]
```

## 源码定位

概念 + 仓库 ADR 实践；模板见 `.ai/templates/adr.md`。

## 最小实现

- 仓库已落地 7 篇 ADR：ADR-001 Java 版本、ADR-002 Kafka 研究优先级、ADR-003 JUnit、ADR-004 跨服务一致性（T-P2 验证后 accepted）、ADR-005 模块化单体（accepted）、ADR-006 技术栈（accepted）、ADR-007 调度协调 etcd（proposed）。
- 索引见 [decisions/README.md](../../decisions/README.md)；验证案例见 [ADR-004](../../decisions/ADR-004-transaction-consistency.md) 与 [ADR-006](../../decisions/ADR-006-project-tech-stack.md)。

## 业务场景

- 适用：技术栈选型、架构拆分、一致性方案、存储/中间件引入、重大迁移。
- 不适用：实现细节（命名/局部重构）不需要 ADR。
- 规模：决策影响面越大，ADR 越需要充分验证与评审。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 无 ADR 记录 | 决策不可追溯 | 重大决策必须落 ADR |
| 不写备选方案 | 无法复核 | 至少对比 2 个方案 |
| 不验证就 accepted | 决策错误 | 最小实验/测试验证 |
| 删除旧 ADR | 丢失历史 | superseded 并链接 |
| 用「最新稳定」当版本 | 不可复现 | 版本政策约束 |
| 不写失效条件 | 过期决策长期使用 | 写明重新评估触发条件 |

## 性能

决策影响性能但不直接产生性能数据；ADR-006 的版本经真实测试验证。

## 方案权衡

| 方案 | 收益 | 代价 | 适用 |
|---|---|---|---|
| ADR + 最小验证（本仓库做法） | 可追溯、基于证据 | 时间成本 | 重大决策 |
| 口头/会议决定 | 快 | 不可追溯、易反复 | 低影响决策 |
| 不做决策长期试点 | 灵活 | 技术债 | 原型阶段 |

## 项目映射

- 交易项目：[ADR-004](../../decisions/ADR-004-transaction-consistency.md)、[ADR-005](../../decisions/ADR-005-project-modular-monolith.md)、[ADR-006](../../decisions/ADR-006-project-tech-stack.md)
- 调度项目：[ADR-007](../../decisions/ADR-007-scheduler-coordination.md)（proposed）

## 验收

- 资产：draft + 仓库 7 篇 ADR 实践证据。
- 个人：能独立写出一篇含备选对比、后果与失效条件的 ADR，并说明可逆性判断。

## 演进与复盘

遗留：ADR-007 仍 proposed（等 etcd 环境）；未做 ADR 评审会议记录。
