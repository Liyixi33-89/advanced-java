---
adr: ADR-005
status: accepted
date: 2026-12-21
deciders: learning-maintainer
scope: project-01-trading-platform architecture
---

# ADR-005 · 交易项目先采用模块化单体而非微服务

## 上下文

交易项目初始阶段要验证交易正确性与一致性，尚未有真实流量和独立团队拆分需求。

## 约束与目标

- 先跑通最小链路，控制复杂度。
- 模块边界清晰，未来可拆。

## 候选方案

| 方案 | 收益 | 代价 | 风险 |
|---|---|---|---|
| 模块化单体（本决策） | 部署简单、事务清晰、调试快 | 单部署单元 | 后期拆分需适配 |
| 直接微服务 | 独立扩缩容 | 分布式事务、运维复杂 | 过早复杂度 |
| 传统分层单体 | 简单 | 边界模糊 | 难拆 |

## 决策

T-P1 以模块化单体实现，包内按 `domain`/`application`/`infrastructure` 分层；已落地。微服务拆分需新的 ADR 和拆分边界证据。

## 优势/代价

优势：开发与测试快、本地事务可靠；T-P1 用真实 MySQL 集成测试验证。代价：扩展性上限单机；未来需拆分。

## 风险与回退

风险：模块边界不清晰演变成大泥球。回退：通过包/模块边界约束；必要时再拆服务。

## 验证

T-P1 已落地 `dev.growth.trading.{common,domain,application,interfaces}` 包结构；11 项 JUnit 测试通过（含真实 MySQL）。
T-P3 压测后决定是否拆分。

## 状态

accepted（2026-12-22，T-P1 落地后评审确认；拆分时开新 ADR）。
