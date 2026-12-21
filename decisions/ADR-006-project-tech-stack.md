---
adr: ADR-006
status: proposed
date: 2026-12-21
deciders: learning-maintainer
scope: project-01/02/03 implementation baseline
---

# ADR-006 · 项目实现技术栈基线（待确认版本）

## 上下文

项目一 README 提到 Spring Boot/MySQL/Redis/MQ，但未确定具体版本。依据版本政策，不能写“最新稳定”，需固定版本与兼容性核查。

## 候选方案

| 方案 | 收益 | 代价 | 风险 |
|---|---|---|---|
| Spring Boot 3.x + JDK 21 + MySQL 8.0（待核对确切版本） | 与现有 JDK 21 一致 | 需核对 Boot/Cloud 兼容矩阵 | 版本漂移 |
| Quarkus/Micronaut | 启动快 | 生态/学习成本 | 团队熟悉度 |
| 原生 JDK HTTP + JDBC | 无框架 | 开发慢 | 不适合项目目标 |

## 决策（proposed）

实现前由维护者确定 Boot/MySQL/消息版本并更新本 ADR；本轮不安装依赖、不声称已认证。

## 优势/代价

优势：明确基线后项目可复现。代价：需查官方兼容矩阵（未联网核查）。

## 风险与回退

风险：版本组合不兼容。回退：降级 Boot/Cloud 或锁定已知兼容组合。

## 验证

T-P0 评审确认版本；T-P1 用固定版本编译与测试。

## 状态

proposed（版本待填）。
