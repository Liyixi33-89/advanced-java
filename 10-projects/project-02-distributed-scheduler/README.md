# 项目二：分布式任务调度平台

> 状态：**S-P1 基础能力有历史验证，S-P2/S-P3 已实现部分组件**。自动调度、Worker 执行归属及网络故障恢复尚未闭环。见 [verification.md](verification.md)。

## S-P0 产物索引

| 产物 | 文件 | 状态 |
|---|---|---|
| PRD | [PRD.md](PRD.md) | draft |
| 架构 | [ARCH.md](ARCH.md) | draft |
| 数据库 | [DB.md](DB.md) | 设计稿；实现版 DDL 已用于历史 MySQL 验证 |
| API | [API.md](API.md) | draft |
| ADR | [ADR-007](../../decisions/ADR-007-scheduler-coordination.md)、[ADR-006](../../decisions/ADR-006-project-tech-stack.md) | ADR-007 proposed（etcd 选型）；ADR-006 已 accepted（待 S-P1 评审复用） |
| TASK | [TASK.md](TASK.md) | S-P1～S-P3 均有实装，缺口按阶段记录 |
| 验证 | [verification.md](verification.md) | 历史组件测试，不是当前提交全量回归 |
| 应用 | [pom.xml](pom.xml) | Spring Boot 3.2.5；任务、分片与执行状态 API |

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
