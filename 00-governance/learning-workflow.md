# 学习闭环

1. **前置检查**：学习者回答基础问题；未知写待确认，不能推断已经会。
2. **原理学习**：说明核心机制、适用边界，复述关键调用链。
3. **源码与实验**：固定版本，先预测，再最小 Demo；记录失败、异常和资源释放。
4. **工程实践**：融入真实任务，覆盖并发、重复、超时不确定性和恢复。
5. **方案评审**：比较另一方案，回答性能、正确性、成本及回退。
6. **能力验收**：用代码/测试/报告/答辩给 L0～L5 等级，不以阅读完成为依据。
7. **复盘归档**：学习者确认后更新进度，补缺口和下一任务。

## 两种状态不能混淆

- 资产：draft / reviewed / experimentally-verified，Agent 可按真实结果记录。
- 个人：not_started / in_progress / awaiting_assessment / blocked / completed，completed 须学习者证据和评审确认。

本次初始化只验证资产；学习者是否掌握未知。初始化完成后直接做线程池前置题，不继续堆目录。

## 阶段产物

项目阶段可用 README、knowledge、architecture、implementation、test-cases、benchmark-report、interview-questions、retrospective。
不适用的性能/架构部分可以写 N/A + 理由，不为“凑八文件”虚造结果；最终看证据与 Gate，而不是文件数。
个人答案不要由 Agent 自动填满；需要提示逐步给，不主动公布全部练习答案。
