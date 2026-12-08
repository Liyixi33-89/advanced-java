# 贡献约定

## 开始前

读 [AGENTS.md](AGENTS.md)、[知识库规则](00-governance/knowledge-base-rules.md) 和目标模块索引。一次贡献一个知识闭环或一项规则修订，禁止批量生成未校核正文。

## 提交流程

1. 明确问题、前置、目标等级、产物与不做什么；查询模块索引，避免同主题双真源。
2. 按 [知识模板](.ai/templates/knowledge.md) 编写；理论注明来源和版本，实验附代码、命令、环境、断言、退出码。
3. 运行 `python tools/check_repository.py` 和目标实验测试。环境阻塞必须原样登记，不改写为 PASS。
4. 更新模块索引，填写 [ADR 模板](.ai/templates/adr.md) 或 [验收模板](.ai/templates/assessment.md)。学习完成状态须学习者证据与评审确认。
5. `git diff --check`；仅暂存明确文件，核查没有密码、token、个人数据、二进制 dump 或生成目录。
6. 提交消息如 `docs: establish concurrency learning task`。PR 写范围、实际检查、风险和后续任务，不宣称生产可用。

## 验证边界

链接检查不是内容正确性检查，单测不是压测，实验通过不是学习者 L4/L5。
涉及 API/版本变更先查 [版本政策](00-governance/version-policy.md)，项目手册旧片段需校核后才能晋升为知识正文。
