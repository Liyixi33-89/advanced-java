---
topic-id: gateway-architecture
stage: L-P3
status: draft
target-level: L4
evidence: theory
env: 概念专题；未引入 Gateway 组件；交易项目为最小 Controller
prerequisites:
  - ../README.md
  - ../../08-high-availability/rate-limiting/circuit-breaker-degrade.md
updated: 2026-12-22
---

# API 网关：路由、鉴权、限流与聚合边界

## 学习目标

能说明网关在系统中的职责（路由、鉴权、限流、灰度、日志）与非职责（业务逻辑、重计算），能对比 Spring Cloud Gateway / Nginx / 自研网关的取舍，能分析网关的单点与性能瓶颈风险。

## 前置检查

1. 网关应该承担哪些职责？哪些不应该？
2. 网关如何按路径/请求头/权重路由？灰度发布怎么实现？
3. 网关鉴权与业务服务鉴权的边界？
4. 网关限流与业务限流的区别？在哪层限？
5. 网关成为瓶颈/单点时如何处理？

## 原理与架构

- **职责**：统一入口、路由转发（路径/域名/权重/标签）、认证鉴权（JWT/Token 校验）、限流熔断（入口保护）、灰度/蓝绿、统一日志与 traceId、协议转换（HTTP→gRPC）。
- **非职责**：核心业务逻辑、复杂聚合（BFF 可作为前置，但不做重计算）、数据持久化。
- **技术选型**：
  - Spring Cloud Gateway（Reactor Netty，非阻塞，Java 生态）；
  - Nginx/OpenResty（高性能、Lua 扩展）；
  - Envoy/Istio（服务网格，云原生）；
  - 自研（可控但成本高）。
- **路由机制**：`RoutePredicate` + `Filter` 链；权重路由/请求头路由实现灰度；上游服务发现（Nacos/Eureka/K8s Service）。
- **性能**：非阻塞 IO 决定并发能力；网关自身不能做阻塞调用；需要压测。
- **高可用**：多实例无状态 + LB；配置中心下发路由；避免单点。

```mermaid
flowchart LR
  C[Client] --> LB[LB/网关多实例]
  LB --> A[鉴权/限流]
  A --> R[路由/灰度]
  R --> S1[order-svc]
  R --> S2[payment-svc]
  LB --> L[日志/trace]
```

## 源码定位

概念专题；未核对 Spring Cloud Gateway 源码。

## 最小实现

- 当前无网关实现；交易项目接口直接走 Spring MVC Controller（T-P1），未做统一鉴权/限流。
- 配置项目 C-P1 规划治理入口能力（未实现）。

## 业务场景

- 适用：多服务统一入口、需要统一鉴权/限流/灰度/日志的系统。
- 不适用：单体小系统（多一层反而增加延迟与运维）；内部服务间调用（用服务网格/直连）。
- 规模：网关 QPS 决定实例数与压测要求；成为全链路瓶颈需扩容/分层。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 网关单点 | 全站不可用 | 多实例 + LB + 健康检查 |
| 网关做重业务 | 延迟/瓶颈 | 只做轻量治理 |
| 限流阈值错误 | 正常流量被拒 | 压测标定 + 灰度 |
| 路由配置错误 | 全量故障 | 配置校验/灰度/回滚 |
| 鉴权缺失 | 安全漏洞 | 网关统一 + 服务端兜底校验 |
| 网关日志量过大 | 存储成本 | 采样/结构化 |

## 性能

网关增加一跳网络与处理开销（毫秒级）；未实测，不写具体延迟。需压测验证单实例 QPS 与 P99。

## 方案权衡

| 方案 | 收益 | 代价 | 适用 |
|---|---|---|---|
| Spring Cloud Gateway | Java 生态、易扩展 | 需调优、阻塞风险 | Java 微服务 |
| Nginx/OpenResty | 高性能、成熟 | Lua 维护 | 入口层 |
| Envoy/Istio | 云原生、mTLS | 复杂度高 | K8s/服务网格 |
| 无网关（直连） | 简单 | 无统一治理 | 小系统 |

## 项目映射

- [交易项目](../../10-projects/project-01-trading-platform/README.md)：可加网关做统一鉴权/限流（T-P3 规划）。
- [配置项目](../../10-projects/project-03-config-governance/README.md)：路由/限流规则可作为配置下发（规划）。

## 验收

- 资产：draft（理论）。
- 个人：能画出网关职责边界与路由/灰度/限流设计，并说明单点与瓶颈对策。

## 演进与复盘

遗留：未引入网关组件，未做网关压测/故障演练。
