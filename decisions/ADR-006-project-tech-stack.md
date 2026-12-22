---
adr: ADR-006
status: accepted
date: 2026-12-21
decided: 2026-12-22
deciders: learning-maintainer
scope: project-01-trading-platform T-P1 baseline (project-02/03 reuse after review)
---

# ADR-006 · 项目实现技术栈基线

## 上下文

项目一 README 提到 Spring Boot/MySQL/Redis/MQ，但未确定具体版本。依据版本政策，不能写“最新稳定”，需固定版本与兼容性核查。本机 m2 缓存已核对下列版本可用。

## 约束与目标

- 与现有 JDK 21 一致；可离线构建（本机缓存）。
- 事务边界清晰、易于 JUnit 集成测试。

## 候选方案

| 方案 | 收益 | 代价 | 风险 |
|---|---|---|---|
| Spring Boot 3.2.5 + JDK 21 + MySQL 8.0（本决策） | 环境现成、Boot parent 管理版本、与 JDK 21 一致 | 需核对 Boot 3.2.x 与 JDK 21 已知支持 | 未来升级需迁移 |
| Spring Boot 3.5.x | 新特性 | 本机未验证该组合在本项目 | 无必要升级 |
| Quarkus/Micronaut | 启动快 | 生态/学习成本 | 团队熟悉度低 |
| 原生 JDK HTTP + JDBC | 无框架 | 开发慢 | 不适合项目目标 |

## 决策（accepted，2026-12-22）

T-P1 采用：Spring Boot **3.2.5**（parent）、JDK **21**、Spring Framework **6.1.6**、MySQL Server **8.0.45**（临时实例）、MySQL Connector/J **8.3.0**、HikariCP **5.0.1**、JUnit Jupiter **5.10.2**。运行时代码无额外第三方库；测试含 `spring-boot-starter-test`、H2（test scope，备用）。

## 优势/代价

优势：明确基线、离线可构建、T-P1 已被真实 MySQL 测试验证。代价：需跟踪 Spring Boot 3.2.x 支持周期与安全更新。

## 风险与回退

风险：版本组合不兼容或安全公告。回退：降级/升级 Spring Boot 并在新 ADR 中记录；保持 `maven.compiler.release=21`。

## 验证

- `mvn -o -B -f 10-projects/project-01-trading-platform/pom.xml test` 通过（11 项，真实 MySQL 8.0.45，见项目 verification.md）。
- 本机 m2 已核对上述 jar 存在。

## 状态

accepted（2026-12-22）。项目二/三复用前需各自评审是否复用此基线。
