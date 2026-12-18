---
adr: ADR-001
status: accepted
date: 2026-12-09
deciders: learning-maintainer
scope: thread-pool lab / future java projects baseline proposal
---

# ADR-001 · Java 版本选择

## 上下文

本仓库需要可复现的 Java 实验和后续项目基线。当前本机环境为 Temurin OpenJDK 21.0.12.1、Maven 3.9.14（2026-12-09 核对）。

## 约束与目标

- JDK LTS，能运行 Maven 插件及 JUnit 5
- 与现有线程池源码和试验保持一致
- 不强制未来项目绑定未核查的最新版本

## 候选方案

| 方案 | 收益 | 代价 | 风险 |
|---|---|---|---|
| OpenJDK 21 (Temurin) | LTS、环境现成、虚拟线程和 JFR 可用 | 需注意 `--release 21` | 未来升级需再测 |
| OpenJDK 17 | 更广泛生态 | 缺虚拟线程、新 GC 特性不完整 | 学习目标受限 |
| 非 LTS（如 22/23） | 新特性 | 支持周期短、插件兼容风险 | 不适合作为基线 |

## 决策

试点和初始基线统一 JDK 21；`maven.compiler.release=21`。不把该决定当作 Spring 等第三方框架版本认证。

## 优势与代价

- 优势：可复现、标准库无第三方 Java 依赖
- 代价：升级需要重新核对源码锚点、JFR 和 API

## 风险与回退

风险：版本漂移导致源码行号不同。回退/迁移：锁定 `java.version`、CI 固定 JDK 21，升级前跑全部测试再更新本 ADR。

## 验证证据

- `verification.md`：Temurin 21.0.12.1、`javac --release 21`
- `tools/check_repository.py` 校验元数据中的 env/links

## 状态

accepted。若后续升级至新 LTS，登记新 ADR 并 `superseded` 本项。
