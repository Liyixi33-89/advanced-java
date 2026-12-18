---
adr: ADR-003
status: accepted
date: 2026-12-18
deciders: learning-maintainer
scope: java lab automated tests
---

# ADR-003 · 引入 JUnit Jupiter 5.12.2 做行为测试

## 上下文

此前 Maven POM 有 Surefire 但没有测试依赖和用例，报告为 No tests to run。原生 Java main 自检存在，但没有进入 Maven 测试生命周期。用户要求增加 JUnit 5 单元测试、并发/故障测试与 CI。

## 候选方案

| 方案 | 收益 | 代价 | 风险 |
|---|---|---|---|
| JUnit Jupiter 5.12.2（本决策） | 标准测试报告、IDE/CI 广泛支持、可参数化和并发测试 | 需引入测试依赖（仅 test scope） | 离线环境需已缓存版本 |
| 保留自定义 main 断言 | 零依赖 | 不被 Surefire 执行、无标准报告 | 测试质量不可观测 |
| 测试库 5.10.2 | 更旧但可用 | 新 API 少 | 无必要降级 |

## 决策

在实验室 POM 引入 `org.junit.jupiter:junit-jupiter:5.12.2`（test scope），Surefire 3.5.3 运行；保留 PowerShell 验证脚本兼容既有方式。若离线依赖缺失，报告 BLOCKED 而非静默下载。

## 优势与代价

优势：JUnit 测试在 `mvn verify` 中真实执行，CI 可收集结果。代价：需维护最小版本。

## 风险与回退

风险：离线仓库缺失。回退：删除 test 依赖并保留原生脚本；当前已核对本地 m2 缓存有 5.12.2。

## 验证

- `mvn -o -B -f 10-projects/project-04-performance-lab/thread-pool/pom.xml verify` 实际执行：`Tests run: 7, Failures: 0, Errors: 0, Skipped: 0`（Surefire 3.5.3）；退出码 0。
- 生成 Surefire 报告及测试数量；不再把 No tests to run 当通过。

## 状态

accepted；具体验证结果见验证报告。
