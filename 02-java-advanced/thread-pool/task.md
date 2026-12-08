# 学习任务：ThreadPoolExecutor 深度学习（试点）

| 项 | 内容 |
|---|---|
| 阶段 | 试点（第 3 天） |
| 角色 | Teacher → Developer → Tester → Mentor |
| 目标 | 能预测并解释线程池在 core / 队列 / max / 拒绝 / 回收 / 异常六种边界下的行为 |
| 目标等级 | L4（核心域），个人当前等级待评估 |
| 前置 | [学习流程](../../00-governance/learning-workflow.md)、[文档标准](../../00-governance/documentation-standard.md)、[版本政策](../../00-governance/version-policy.md) |

## 必读输入

- [AGENTS.md](../../AGENTS.md)
- [00-governance](../../00-governance/README.md)
- [02-java-advanced 模块索引](../README.md)
- [知识文档](thread-pool-executor.md)
- [实验 README](../../10-projects/project-04-performance-lab/thread-pool/README.md)

## 执行步骤

1. **检查前置**：回答知识文档的“前置检查”5 题；未知写“待确认”，不要推断已经会。
2. **检查文档完整性**：用 [文档标准](../../00-governance/documentation-standard.md) 对照知识文档；缺章节则按 [知识模板](../../.ai/templates/knowledge.md) 补齐。
3. **源码调用链**：按 JDK 21.0.12.1 源码讲解 `execute()` → `addWorker()` → `runWorker()` → `getTask()` → `processWorkerExit()` 的调用与状态变化。
4. **运行前预测**：先填写 [练习](exercises.md) 中 E1～E5 的预测，再运行实验。**不要先看答案。**
5. **运行实验**：执行 [验证脚本](../../tools/verify-thread-pool.ps1)，记录退出码和完整输出。
6. **独立练习**：完成 [10 道练习](exercises.md)，先自己作答，再对照文档订正。
7. **方案评审**：比较“显式 ThreadPoolExecutor”与“Executors 工厂方法”，说明边界、风险、成本与回退。
8. **能力验收**：按 [验收模板](../../.ai/templates/assessment.md) 判定等级；未通过则写补充任务。

## 约束

- 只讲原理，不主动公布全部练习答案。
- 所有代码标明运行环境（JDK 21.0.12.1 / Windows 11）。
- 未实际运行的代码不得标记为已验证。
- 不自动更新 [学习进度](../../01-roadmap/learning-progress.md) 的个人状态；完成需提交证据与评审确认。
- 对照 [资产验证报告](../../10-projects/project-04-performance-lab/thread-pool/verification.md)区分“机器通过”和“个人掌握”。
