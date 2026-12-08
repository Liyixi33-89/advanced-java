# 生成代码实验

**角色**：Tester（设计）→ Developer（实现）。

## 必读

`AGENTS.md`、`00-governance/version-policy.md`、`00-governance/quality-gates.md`、[实验模板](../templates/lab.md)、[实验报告模板](../templates/experiment-report.md)。

## 步骤

1. 明确要验证的机制和至少 5 个实验，每个实验写清：预测、输入、断言、失败信号。
2. 设计一条负样本：证明实验在错误配置下会失败，而不是永远输出成功。
3. 代码只依赖已核对版本；不自动安装新依赖。写清编译/运行命令和 JDK 版本。
4. 覆盖资源清理：线程退出、连接释放、超时、中断。
5. 实际运行，记录环境、命令、退出码、完整输出；失败原样保留，不得改写为 PASS。
6. 未运行时报告状态只能是 NOT_RUN，环境问题是 BLOCKED。

## 输出

实验代码路径、断言清单、真实 [实验报告](../templates/experiment-report.md) 状态、待补实验。

## 禁止

用 sleep 实验冒充容量压测；用输出关键词代替退出码断言；把未跑代码标为已验证。
