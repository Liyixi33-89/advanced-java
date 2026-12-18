# 项目四：性能实验室

> 状态：**试点已运行**。E01 线程池实验已验证；E02～E12 路线已登记但均为 NOT_RUN，详见 [实验路线](experiment-roadmap.md)。

## 定位

先于三大正式项目建设的实验载体：用最小可运行代码复现并验证底层机制，提供真实证据而不是估算。与正式项目的关系是“机制先行、项目复用”。

## 已有实验

| 实验 | 状态 | 入口 |
|---|---|---|
| ThreadPoolExecutor（E1～E5） | 已运行，见报告 | [实验 README](thread-pool/README.md) / [验证报告](thread-pool/verification.md) |

## 待补实验

CPU 飙高、内存泄漏、频繁 GC、锁竞争、虚拟线程对比。按 [学习流程](../../00-governance/learning-workflow.md) 逐个闭环，不批量生成。

## 环境

JDK 21.0.12.1（Temurin），无第三方 Java 依赖；具体命令见各实验 README。版本纪律见 [版本政策](../../00-governance/version-policy.md)。

## 验收

实验代码必须通过 [验证脚本](../../tools/verify-thread-pool.ps1)与[仓库检查](../../tools/check_repository.py)；机器通过只证明资产，个人掌握仍需 [学习者验收](../../01-roadmap/assessment-standard.md)。
