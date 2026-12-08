# 生成知识文档

**角色**：Developer（成文）→ Reviewer（自检）。

## 必读

`AGENTS.md`、`00-governance/documentation-standard.md`、`00-governance/knowledge-base-rules.md`、`00-governance/version-policy.md`、目标模块 `README.md`、[知识模板](../templates/knowledge.md)。

## 输入

主题、学习阶段、目标等级、已有文档路径（如有）。

## 步骤

1. 先查索引，确认该主题没有第二真源；有则改为补充链接。
2. 给出前置检查 3～5 题；未知写“待确认”。
3. 按模板写正文，必须包含：学习目标、原理与架构、源码定位（精确版本）、最小实现、业务场景、故障与边界、性能、方案权衡（至少一种替代）、项目映射、验收、演进与复盘。
4. 标注每条结论的来源：理论 / 源码核对 / 实验 / 生产经验；没有证据写“未实测”“暂无”。
5. 更新模块索引，把新文档登记为真实状态（planned/draft/reviewed/experimentally-verified）。

## 输出

文档路径、状态、未完成项、需要实验验证的断言清单。

## 禁止

批量生成无校核正文；编造压测数字或访问日期；把示意代码写成可上线实现；替用户标记 completed。
