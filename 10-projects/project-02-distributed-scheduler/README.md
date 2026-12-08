# 项目二：分布式任务调度平台

> 状态：**planned**。尚未实现。

## 考察重点

分布式协调、Leader 选举、租约、任务分片、故障恢复与幂等。对应 [能力矩阵](../../01-roadmap/competency-matrix.md)的分布式与稳定性域。

## 前置

- [交易项目](../project-01-trading-platform/README.md)完成一个完整闭环（不并行启动）
- L-P3 分布式专题达到目标等级
- 版本与组件选型做 ADR

## 阶段划分（S-Pn）

| 阶段 | 内容 | 产物 |
|---|---|---|
| S-P0 | 需求边界、故障模型、ADR | architecture、adr |
| S-P1 | 选举、租约与旧任期 fencing | implementation、test-cases |
| S-P2 | 任务 attempt、分片与重调度 | implementation、failure-analysis |
| S-P3 | 故障演练与恢复 | 故障报告、观测证据 |
| S-P4 | 答辩与复盘 | interview-questions、retrospective |

## 验收

按 [质量 Gate](../../00-governance/quality-gates.md)。特有断言：旧任期被存储拒绝、超时后副作用不重复、恢复语义可解释。历史草案见 [存档](../../docs/advanced-java/02-分布式任务调度平台.md)，仅参考。
