---
topic-id: automated-testing-strategy
stage: L-P5
status: draft
target-level: L4
evidence: theory + experiment
env: JUnit 5（ADR-003）；交易项目 19 项真实 MySQL 测试；E01～E12 实验断言
prerequisites:
  - ../README.md
  - ../../decisions/ADR-003-junit-test-framework.md
  - ../../10-projects/project-01-trading-platform/TEST.md
updated: 2026-12-22
---

# 自动化测试策略：分层、负样本与可信度

## 学习目标

能设计测试金字塔（单元/集成/端到端）与各层比例，能区分「测实现」与「测行为/契约」，能为每个故障路径设计负样本，能说明测试可信度（flaky、环境依赖、时间依赖）与 CI 中的取舍。

## 前置检查

1. 单元测试与集成测试的边界怎么划？哪些必须集成？
2. 为什么测试必须包含「失败场景」而不是只测 happy path？
3. 时间依赖的测试为什么容易 flaky？如何让它稳定？
4. 测试与生产代码的比例/数量有硬指标吗？
5. 覆盖率 100% 能保证质量吗？为什么？

## 原理与架构

- **分层**：
  - 单元：纯逻辑（状态机、金额计算、并发扣减），快、无外部依赖；
  - 集成：真实数据库/HTTP，验证 SQL/事务/并发（如交易项目真实 MySQL）；
  - 契约/端到端：接口契约、跨模块链路；
  - 故障注入：注入失败/重复/超时验证补偿路径。
- **行为 vs 实现**：测行为（输入→可观察输出）而非内部实现细节，避免重构即坏。
- **负样本**：非法状态流转、金额不符、库存不足、重复回调、投递失败、重复消费、超时释放等必须断言「被拒绝/不重复」。
- **可信度**：
  - flaky 来源：时间依赖（sleep/固定时钟）、端口冲突、并发时序、外部服务不稳；
  - 处理：可注入时钟、显式等待条件、测试隔离（每用例清理数据）、失败重跑定位而非直接忽略。
- **CI 取舍**：快速测试每次提交跑；重型/环境依赖测试单独任务或按需触发；失败必须可复现（附命令与报告）。
- **测试数据**：用例间隔离，不依赖共享状态；真实 MySQL 测试用临时实例/专用库并在 BeforeEach 清理。

```mermaid
flowchart LR
  U[单元测试 快] --> I[集成测试 真实DB]
  I --> C[契约/端到端]
  C --> F[故障注入]
  F --> G[CI 门禁]
```

## 源码定位

概念 + 仓库实现；测试框架 ADR-003 已 accepted（JUnit 5）。

## 最小实现

- 交易项目 T-P1/T-P2：`Tests run: 19, Failures: 0, Errors: 0` —— 3 状态机单测 + 8 集成/并发 + 8 故障/补偿测试（真实 MySQL 8.0.45）；见 [交易项目验证](../../10-projects/project-01-trading-platform/verification.md)。
- 性能实验室 E01～E12：每个实验都有断言与 PASS/FAIL 报告；见 [性能实验室](../../10-projects/project-04-performance-lab/thread-pool/README.md)。
- 仓库检查工具自带负样本自测（`tools/check_repository.py` 的 `self_test`）。
- 过程中真实暴露的缺陷案例：交易 T-P2 `findExpired` 漏查 `order_no` 列，由过期释放测试直接发现并修复。

## 业务场景

- 适用：所有需要回归保护的业务逻辑、并发/事务/补偿路径。
- 不适用：纯展示型/无逻辑代码可少写测试；但不能没有冒烟检查。
- 规模：测试数量增长需并行/分层运行；真实 DB 集成测试需环境管理。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 只测 happy path | 故障路径无覆盖 | 负样本必测 |
| 时间依赖 | flaky | 注入时钟/条件等待 |
| 共享测试数据 | 用例互相污染 | 每用例清理/独立库 |
| 外部依赖不稳 | 随机失败 | 测试替身/专用实例 |
| 追求覆盖率数字 | 虚假安全感 | 看关键路径与断言质量 |
| 失败即忽略 | 缺陷被掩盖 | 失败必须定位并修复 |

## 性能

单元测试毫秒级，集成测试秒级；交易 19 项测试本机约 5～6 秒。未做大型测试套件基准。

## 方案权衡

| 方案 | 收益 | 代价 | 适用 |
|---|---|---|---|
| 分层 + 真实 DB 集成（本仓库） | 真实可信 | 需环境 | 交易/数据类服务 |
| 全部 mock | 快 | 漏真实 SQL/事务问题 | 纯逻辑层 |
| 全部端到端 | 最真实 | 慢/脆弱 | 核心链路冒烟 |

## 项目映射

- [交易项目](../../10-projects/project-01-trading-platform/README.md)：19 项 JUnit（含真实 MySQL）为测试策略载体。
- [性能实验室](../../10-projects/project-04-performance-lab/thread-pool/README.md)：E01～E12 断言与验证报告。

## 验收

- 机器：`mvn -o -B -f 10-projects/project-01-trading-platform/pom.xml test` → `Tests run: 19, Failures: 0, Errors: 0`；`tools/verify-e02-e12.ps1`、`tools/verify-thread-pool.ps1` PASS。
- 个人：能为一个改动设计分层测试与负样本，并解释 flaky 治理。

## 演进与复盘

遗留：未接覆盖率统计；未引入契约测试（OpenAPI/Pact）；CI 中未跑交易项目真实 MySQL 测试（需本地/专用实例）。
