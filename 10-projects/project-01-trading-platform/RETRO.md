# 项目一 T-P0 · 复盘记录

> 状态：**draft**。尚未有实现/压测/故障数据，以下为待验证清单，不是已完成复盘。

## 当前阶段复盘（T-P0 草案）

### 已完成

- 产物草案：PRD/ARCH/DB/API/TASK/TEST/BENCHMARK/DEPLOY。
- 相关 ADR（proposed）：ADR-004 一致性、ADR-005 模块化单体、ADR-006 技术栈基线。

### 遇到的问题

- 部分机制专题（InnoDB/MVCC/Outbox/缓存一致性）只有理论正文，缺实验证据。
- 技术栈具体版本未核对，ADR-006 需填版本。

### 下一步（按依赖）

1. 确认 ADR-006 版本并补 T-P0 评审记录。
2. T-P1 先实现库存条件更新 + 下单链路，用 E08 思路做并发测试。
3. T-P2 做 Outbox 投递与消费幂等实验（可复用 E11 模型思路）。

### 技术债（待还）

- 无真实集成测试、无压测、无部署演练。
- 跨服务一致性方案仍 proposed，未实现。

## 后续复盘模板（T-P1..T-P4 使用）

记录：日期、现象/触发、观测数据、根因、修复、改进项、同类问题排查、是否更新 ADR。

## 关联

[TASK.md](TASK.md)、[00-governance/quality-gates.md](../../00-governance/quality-gates.md)、[00-governance/learning-workflow.md](../../00-governance/learning-workflow.md)。
