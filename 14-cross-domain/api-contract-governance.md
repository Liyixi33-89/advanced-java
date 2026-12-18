---
topic-id: api-contract-governance
stage: L-P4
status: draft
target-level: L4
evidence: theory
env: "与具体技术栈无关的概念专题；本轮未联网核查标准版本"
prerequisites:
  - ../01-roadmap/competency-matrix.md
  - ../00-governance/documentation-standard.md
updated: 2026-12-18
---

# API 与契约治理

## 学习目标

设计可演进、可校验、可回滚的接口契约：兼容性判断、版本策略、幂等与错误码治理。

## 前置检查

1. 什么改动是向后兼容的？新增可选字段与新增必填字段的区别？
2. 幂等键应放在 header、body 还是业务表？谁负责生成？
3. 接口版本放在 URL、header 还是独立路由？各自代价是什么？
4. 契约测试和集成测试的边界是什么？为什么契约测试不能替代业务测试？

## 原理与架构

契约由请求/响应 schema、状态码、错误码、幂等语义、兼容性承诺和调用方责任组成。治理链路：schema 定义 → 生成/校验 → 契约测试 → 版本发布 → 弃用公告 → 灰度迁移 → 下线。

```mermaid
flowchart LR
    A[Schema 真源] --> B[生成代码/文档]
    B --> C[契约兼容性检查]
    C --> D[集成测试/调用方验证]
    D --> E[发布与灰度]
    E --> F[遥测/错误率]
    F --> G[弃用/下线]
```

## 源码定位

无具体组件源码；不引用未核对的框架版本。实现前按 [版本政策](../00-governance/version-policy.md) 核对 Spring/OpenAPI/网关版本。

## 最小实现

未在本轮实现服务；可落地步骤：以 OpenAPI/JSON Schema 为契约真源，保存到仓库，CI 对 PR 做 backward compatibility diff。检查器 `tools/check_repository.py` 已能校验文档元数据和链接，但不执行 API 契约 diff。

## 业务场景

- 适用：多服务、多团队、跨版本并存、对外 API。
- 不适用：内部私有方法、一次性脚本。
- 规模：接口多、消费者多时治理收益最大；小团队可先做 schema 校验和弃用清单。

## 故障与边界

| 场景 | 表现 | 处理 |
|---|---|---|
| 非兼容字段变更 | 老客户端解析失败 | 版本化、可选字段、兼容窗口 |
| 超时重试 | 重复创建订单/扣款 | 幂等键 + 幂等表 + 状态机 |
| 错误码不一致 | 调用方无法分类处理 | 错误码目录 + 契约测试 |
| 下线旧版本 | 未知调用方中断 | 调用遥测 + 弃用期 + 双写兼容 |

## 性能

契约检查在 CI 执行，不是运行时性能瓶颈；schema 校验会增加网关 CPU。未做基准，不能声称具体延迟。

## 方案权衡

| 方案 | 收益 | 代价 | 风险 |
|---|---|---|---|
| Schema 真源 + CI 兼容性检查 | 早期发现破坏性变更 | 需要维护 schema | 生成工具版本需锁定 |
| 手工版本管理 | 灵活 | 易漂移 | 缺少自动检查 |
| 无版本化 | 简单 | 破坏调用方 | 线上事故 |

## 项目映射

- [交易项目](../10-projects/project-01-trading-platform/README.md) 的接口层应复用本治理流程。
- [调度项目](../10-projects/project-02-distributed-scheduler/README.md) 的 API 版本与幂等键需独立登记 ADR。

## 验收

- 资产：本文档通过元数据/链接检查（实际执行见本轮验证报告）。
- 实验：尚未做 OpenAPI diff 工具实验，标 NOT_RUN；下一步选一个 schema 工具做破坏性变更负样本。
- 个人：能解释兼容性规则、幂等键设计与弃用流程后进入 L4 答辩。

## 演进与复盘

规模增长后从 `v1/v2` 手工版本走向自动 contract diff 与消费者清单；回退方案保留旧 schema 并灰度切流。当前遗留：契约工具选型 ADR、运行时 schema 校验性能测试。
