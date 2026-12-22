---
topic-id: ci-cd-pipeline
stage: L-P5
status: draft
target-level: L4
evidence: theory
env: 仓库已有 4 个 GitHub Actions 工作流且全绿；未做部署/CD 流水线
prerequisites:
  - ../README.md
  - ../automated-testing/automated-testing-strategy.md
  - ../../00-governance/quality-gates.md
updated: 2026-12-22
---

# CI/CD：质量门禁自动化与交付流水线

## 学习目标

能设计 CI 检查清单（构建/测试/静态检查/安全/契约），能说明门禁失败即阻断、如何缩短反馈时间、如何做可回滚的 CD（灰度/蓝绿/回滚），能区分 CI（持续集成）与 CD（持续交付/部署）。

## 前置检查

1. CI 与 CD 的区别？持续交付与持续部署的区别？
2. 哪些检查应作为合并阻断项？
3. CI 为什么会变慢？如何优化（缓存/并行/增量/分阶段）？
4. CD 的原子发布与回滚如何设计？
5. 为什么「本地能跑」不代表 CI 通过？（环境一致性）

## 原理与架构

- **CI 流水线**：检出 → 依赖缓存 → 构建 → 测试 → 静态检查/安全 → 打包；任一失败即阻断合并。
- **CD**：
  - 持续交付：随时可发布（人工触发）；
  - 持续部署：自动到生产；
  - 发布策略：滚动、蓝绿、金丝雀（灰度）；配套回滚（镜像版本回退/开关）。
- **反馈速度**：快速失败（fail fast），并行任务，依赖缓存（Maven/npm），只跑受影响模块（增量）。
- **环境一致性**：锁定版本（`uv.lock`/Maven 版本/基础镜像）、容器化减少「我这能跑」；配置与密钥分离（密钥不进仓库，用 CI secret）。
- **门禁**：质量 Gate 中所有检查（仓库检查、markdown、安全、构建、测试）都应是自动可复跑的。
- **可追溯**：每次发布对应 commit/tag + 产物 + 测试报告。

```mermaid
flowchart LR
  P[Push/PR] --> B[构建]
  B --> T[测试]
  T --> Q[静态/安全检查]
  Q --> A[产物/镜像]
  A -->|人工/自动| D[CD 灰度发布]
  D --> R[监控/回滚]
```

## 源码定位

概念 + 仓库工作流；工作流文件在 `.github/workflows/`。

## 最小实现

- 当前 CI：`.github/workflows/repository-check.yml`、`markdown-check.yml`、`security-check.yml`、`java-build.yml`；每次 push 到 main 运行，最近提交（如 `b04faa8`）四个工作流均 success。
- 工具：`tools/check_repository.py`、`tools/check_security.py`、`markdownlint-cli2`、`mvn`。
- 未实现 CD（无部署环境/无容器化/无发布流水线）；交易项目测试需要临时 MySQL，CI 未包含真实 DB 测试。

## 业务场景

- 适用：多人协作/需要稳定交付的仓库。
- 不适用：个人一次性脚本（本地检查即可）。
- 规模：任务数/时长随项目增长，需缓存与并行控制成本。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 门禁不阻断 | 问题进主干 | 失败即 fail |
| CI 太慢 | 绕过/等待 | 缓存/并行/增量 |
| 环境不一致 | 本地过 CI 挂 | 容器化/锁版本 |
| 密钥进仓库 | 泄露 | secret 管理 + 扫描 |
| 发布无回滚 | 故障扩散 | 蓝绿/灰度/版本回退 |
| 无产物/报告留存 | 不可追溯 | 归档产物与测试报告 |

## 性能

CI 时长是核心体验指标；本仓库四工作流约 20～70 秒级（最近提交 java-build 约 1 分钟）。未做更大仓库基准。

## 方案权衡

| 方案 | 收益 | 代价 | 适用 |
|---|---|---|---|
| GitHub Actions 分工作流（本仓库） | 简单、免费额度 | 依赖平台 | 开源/小团队 |
| 自建 Jenkins/GitLab CI | 可控/内网 | 运维成本 | 企业内网 |
| 无 CI 仅本地 | 零成本 | 质量不可保证 | 个人试验 |

## 项目映射

- 交易项目：[java-build.yml](../../.github/workflows/java-build.yml) 构建测试。
- 规则来源：[00-governance/quality-gates.md](../../00-governance/quality-gates.md)。

## 验收

- 资产：draft + 仓库 4 个工作流真实运行证据（最近提交全绿）。
- 个人：能设计一条门禁流水线并说明失败阻断、缓存与回滚策略。

## 演进与复盘

遗留：未实现 CD/容器化/发布回滚；CI 未覆盖交易项目真实 MySQL 测试；无测试报告归档。
