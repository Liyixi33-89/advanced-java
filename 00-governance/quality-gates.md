# 质量 Gate

## 资产 Gate

| Gate | 条件 | 证据 |
|---|---|---|
| G0 基础设施 | 规则、索引、模板、状态分离齐全 | 仓库检查 + 人工评审 |
| G1 文档 | 前置、机制、边界、替代方案、来源与实验计划齐全 | 目标文档 + review |
| G2 实验 | 编译成功、断言通过、失败可检测、线程/资源退出 | 环境、命令、退出码、完整输出 |
| G3 工程 | 并发/异常/恢复、事务边界、监控和回退有证据 | 集成/故障测试与 ADR |
| G4 个人能力 | 独立实现、解释复杂边界或决策答辩 | 学习者提交 + 评审确认 |

G0～G2 通过不自动推导 G3/G4。短实验不能证明 99.95% 可用性、容量上限、生产就绪或用户达到高级。

## 命令

```powershell
python tools/check_repository.py
powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-thread-pool.ps1
```

检查工具必须自测断链/围栏未闭合负样本；实验测试进程失败必须非零退出，不用输出关键词冒充成功。
Maven 验证见实验 README；若插件未缓存，先报告环境阻塞，不能未经请求下载新依赖。

## 自动验收报告（任务结束必交）

每次 Agent 任务结束输出：改动文件清单、执行过的命令与退出码、通过/失败/阻塞/未运行项、原始报告路径、局限与下一步；不得只写“已完成”。
Markdown/元数据检查由 `tools/check_repository.py`；JUnit 由 Maven Surefire（`mvn -f ... verify`）执行；发布安全由 `tools/check_security.py` 与 GitHub Actions 执行。
CI 工作流不得用 `|| true` 或注释忽略失败步骤；可选步骤缺失必须明确记 BLOCKED/SKIPPED，不作为通过。

## 报告要求

环境/代码版本、输入、预期断言、执行命令、退出码、实际输出、失败或阻塞、局限、待补任务。
未跑记 NOT_RUN，环境问题记 BLOCKED，失败记 FAIL，只有执行且断言成立记 PASS。

## 发布 Gate

只提交明确范围，检查 staged 内容；敏感配置、私钥、token、个人资料、构建产物、临时目录不上传。
历史草稿带风险声明，真实学习进度不靠示例数据填满。
