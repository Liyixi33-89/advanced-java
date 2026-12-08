# AI 任务与模板

本目录只放 Agent 执行约定、固定任务提示词和文档模板，**不放知识正文**。知识正文在 `02～09`，学习证据在 `10-projects`，个人进度在 `01-roadmap`。

- [rules](rules/README.md)：角色、任务契约、证据纪律
- [prompts](prompts/README.md)：固定任务提示词，共 8 个
- [templates](templates/README.md)：知识、ADR、验收、实验报告等模板

## 使用原则

1. 每次任务先读 [AGENTS.md](../AGENTS.md)、[00-governance](../00-governance/README.md)、目标模块 `README.md` 和当前任务文件，再选择提示词。
2. 提示词不能越过 [质量 Gate](../00-governance/quality-gates.md) 和 [进度规则](../00-governance/learning-workflow.md)。
3. Agent 产出的是**资产**（文档、代码、报告），不是个人能力等级。是否掌握由学习者提交证据并确认。
4. 模板是最小结构，允许按主题裁剪；裁剪时写 `N/A + 理由`，不留空占位冒充完成。
