---
topic-id: sentinel-flow-degrade
stage: L-P3
status: draft
target-level: L4
evidence: theory
env: 概念专题；未引入 Sentinel；限流策略见 08/rate-limiting
prerequisites:
  - ../README.md
  - ../../08-high-availability/rate-limiting/circuit-breaker-degrade.md
  - ../../08-high-availability/circuit-breaking/circuit-breaking-state-machine.md
updated: 2026-12-22
---

# Sentinel：流量控制、熔断降级与规则动态化

## 学习目标

能区分 Sentinel 的流控（QPS/线程数、直接/关联/链路）、熔断降级（慢调用比例/异常比例/异常数）、热点参数限流与系统保护规则，能说明规则存储与动态推送机制（Nacos 等）以及集群流控的取舍。

## 前置检查

1. Sentinel 的流控模式（直接/关联/链路）分别是什么场景？
2. 熔断降级的三类触发指标？与 Hystrix/Resilience4j 的差异？
3. 热点参数限流解决什么问题？
4. 规则存在哪里？如何动态推送？客户端规则拉取失败会怎样？
5. 集群流控与单机限流的区别与代价？

## 原理与架构

- **核心概念**：资源（Resource，方法/接口）、规则（Rule）、Slot 链（责任链模式：NodeSelector → ClusterBuilder → Statistic → Flow → Degrade → System → Authority）。
- **流控规则**：阈值类型 QPS/并发线程数；流控模式直接（自身）、关联（关联资源达到阈值限自己）、链路（入口链路）；流控效果快速失败/Warm Up/排队等待。
- **熔断降级**：慢调用比例、异常比例、异常数；熔断时长、最小请求数、统计窗口；OPEN 后进入半开探测。
- **热点参数限流**：对同一资源的不同参数值分别限流（如按商品 ID），需 `@SentinelResource` 的 `blockHandler`/`fallback`。
- **系统保护**：Load/CPU 使用率/平均响应时间/并发线程数入口保护。
- **规则管理**：内存中 Map；通过 Dashboard 推送或数据源（Nacos/ZK/文件）动态加载；应用重启后规则恢复依赖数据源，纯内存规则会丢。
- **集群流控**：Token Server 统一分配配额，解决多实例单机阈值叠加超标；代价是 Token Server 高可用与额外延迟。

```mermaid
flowchart LR
  R[请求] --> S[Slot 链]
  S --> F[FlowSlot 流控]
  F --> D[DegradeSlot 熔断]
  D --> P[ParamFlowSlot 热点]
  P --> B[业务方法]
  S -.规则.-> DS[(Nacos/文件数据源)]
```

## 源码定位

概念专题；未核对 Sentinel 源码（版本待选型，遵循版本政策，不在正文写“最新稳定”）。

## 最小实现

- 当前无 Sentinel 引入与实验；交易项目 T-P3 计划限流/熔断演练。
- 限流/熔断策略正文见 [限流熔断降级](../../08-high-availability/rate-limiting/circuit-breaker-degrade.md) 与 [熔断状态机](../../08-high-availability/circuit-breaking/circuit-breaking-state-machine.md)。

## 业务场景

- 适用：入口限流、热点参数限流（秒杀）、依赖慢调用熔断、系统过载保护。
- 不适用：无并发/无依赖的小服务；不需要全链路规则治理的场景可用更轻量的本地限流。
- 规模：多实例入口限流需集群流控或网关统一限流；Dashboard 生产需权限控制。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 规则仅存内存 | 重启后规则丢失 | 持久化到 Nacos/文件 |
| 规则推送失败 | 配置不一致 | 拉取重试/本地缓存 |
| 阈值设置过低 | 正常流量被拒 | 压测标定 + 灰度 |
| blockHandler 缺失 | 限流异常直接抛出 | 配置 fallback/默认值 |
| 集群流控 Token Server 故障 | 限流失效/报错 | 高可用 + 降级单机限流 |
| 忽略线程数限流 | 慢依赖拖满线程池 | 结合隔离与超时 |

## 性能

规则匹配为内存操作，开销较小；集群流控增加一次网络往返。未实测，不写具体延迟。

## 方案权衡

| 方案 | 收益 | 代价 | 适用 |
|---|---|---|---|
| Sentinel + Nacos 规则 | 动态规则、控制台 | 组件/运维 | Spring Cloud 生态 |
| Resilience4j（库内） | 轻量、无独立服务 | 无控制台/集群流控 | 简单服务 |
| 网关统一限流 | 入口保护 | 只覆盖入口 | 全站入口 |
| 集群流控 | 精确总配额 | Token Server HA | 多实例精确限流 |

## 项目映射

- [交易项目](../../10-projects/project-01-trading-platform/README.md)：下单入口限流/熔断（T-P3 规划）。
- [配置项目](../../10-projects/project-03-config-governance/README.md)：限流规则可作为配置项下发（C-P1 规划）。

## 验收

- 资产：draft（理论）。
- 个人：能配置流控/熔断/热点规则并解释规则持久化与集群流控取舍。

## 演进与复盘

遗留：未引入 Sentinel 组件；未做规则动态推送与集群流控实验。
