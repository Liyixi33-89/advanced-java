---
topic-id: code-quality-rules-and-tooling
stage: L-P5
status: draft
target-level: L4
evidence: theory
env: 仓库已落地 check_repository.py / markdownlint / check_security.py / 4 个 CI 工作流
prerequisites:
  - ../README.md
  - ../../00-governance/quality-gates.md
  - ../../CONTRIBUTING.md
updated: 2026-12-22
---

# 代码质量：规范、静态检查与负样本

## 学习目标

能把团队规范落成可被工具执行的检查，能为每条规则设计负样本验证其有效性，能说明「规则太多/无自动检查/无负样本」三种失效模式，并能在不拖慢交付的前提下设阈值与豁免流程。

## 前置检查

1. 团队规范写在文档里和写成检查脚本，差别在哪？
2. 什么是一条规则的最小验证方式？（正样本通过 + 负样本失败）
3. 静态检查误报怎么处理？豁免要不要留痕？
4. 格式类检查与逻辑/架构类检查，哪个优先自动化？
5. 规则数量多少合适？为什么规则越多不一定越好？

## 原理与架构

- **规则分层**：
  - 格式（缩进/换行/命名）——交给工具自动修（markdownlint、formatter）；
  - 结构与链接（目录必备文件、失效相对链接、front matter 元数据、重复正文）——自研脚本；
  - 安全（凭据标记、构建产物入库）——正则/扫描脚本；
  - 逻辑/设计（状态机非法流转、幂等、边界）——测试用例承载。
- **可执行性**：规范必须是「可被机器判定」的；不能被判定的规范要转成评审清单或模板，不要伪装成检查。
- **负样本（Negative Sample）**：每条规则都要有「违规输入必须 FAIL」的自测。没有负样本的检查会静默失效（例如正则写错永远匹配不到）。
- **豁免机制**：行内注释/白名单 + 记录理由 + 有效期，避免「全局关闭」。
- **成本控制**：检查要快（秒级），CI 反馈慢会让人绕过；重型分析放异步或 PR 标签触发。
- **渐进收紧**：新规则先 warn/报告模式（Report-Only），稳定后再阻断。

```mermaid
flowchart LR
  R[规范条文] --> T[可执行检查]
  T --> P[正样本 PASS]
  T --> N[负样本 FAIL]
  P --> CI[CI 阻断]
  N --> CI
  CI --> E[豁免留痕]
```

## 源码定位

概念 + 仓库实现；未引入 SonarQube/Checkstyle 等外部工具。

## 最小实现

- 仓库规则与工具：
  - `tools/check_repository.py`：必需文件、markdown 链接/代码围栏、front matter 元数据、重复正文；内置 `self_test()` 正负样本自测（如断链、越界链接、绝对路径、未闭合围栏、非法 status、缺失前置、伪 verified、重复正文）。
  - `tools/check_security.py`：凭据标记与构建产物扫描（`--staged` 模式）。
  - `tools/knowledge_metrics.py`：资产指标，不把目录数当完成数。
  - `.github/workflows/`：repository-check、markdown-check、security-check、java-build 四个 CI。
- 自测样例见 [tools/check_repository.py](../../tools/check_repository.py) 的 `self_test` 函数。

## 业务场景

- 适用：多人协作仓库、知识库/代码混合仓库、需要强制质量门禁的团队。
- 不适用：一次性脚本/个人试验项目（规则成本 > 收益）。
- 规模：规则数量与 CI 时长需平衡；超过阈值要拆分/并行。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 规则只写在文档 | 无人执行 | 落成可执行检查 |
| 无负样本 | 规则静默失效 | 每条规则配负样本自测 |
| 误报无豁免 | 绕过/全局关闭 | 行内豁免 + 理由 + 期限 |
| 检查太慢 | 开发者绕过 | 秒级反馈、重型异步 |
| 规则过多 | 维护成本高 | 按价值裁剪、渐进收紧 |
| 检查覆盖不到 | 盲区（如逻辑缺陷） | 由测试/评审补位 |

## 性能

检查耗时需可控（仓库 264 篇 markdown 的 repository-check 为秒级）；未做大规模仓库基准。

## 方案权衡

| 方案 | 收益 | 代价 | 适用 |
|---|---|---|---|
| 自研脚本 + CI（本仓库） | 轻量、可控、负样本可测 | 覆盖面有限 | 中小仓库/知识库 |
| SonarQube 等平台 | 覆盖面广 | 部署与维护成本 | 大型代码库 |
| 只靠人工评审 | 零成本 | 不可靠、不可追溯 | 极小团队 |

## 项目映射

- 仓库治理：`00-governance/quality-gates.md` 是质量闸门真源。
- 规则已应用于线程池试点：[验证报告](../../10-projects/project-04-performance-lab/thread-pool/verification.md)。

## 验收

- 资产：draft + 仓库真实工具与 CI 证据。
- 个人：能为一条团队规范写出可执行检查、负样本与豁免流程。

## 演进与复盘

遗留：未接入格式化/静态分析器（如 Spotless/SpotBugs）；未设规则分级（error/warn）。
