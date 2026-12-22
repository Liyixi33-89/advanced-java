---
topic-id: load-testing-methodology
stage: L-P3
status: experimentally-verified
target-level: L4
evidence: theory + experiment
env: Temurin 21.0.12.1 / Windows 11 / 16 CPU；实验 E12（本机回环微基准，非生产压测）
prerequisites:
  - ../README.md
  - ../performance-methodology/README.md
updated: 2026-12-22
---

# 压测方法与指标：负载模型、P99 与报告规范

## 学习目标

能设计压测场景（并发/请求量/数据分布/持续时间），能正确解读成功吞吐、拒绝率与 P50/P95/P99，能写出含硬件与局限的压测报告，能识别「微基准≠容量结论」。

## 前置检查

1. 并发数与 QPS 的关系？固定线程数下 QPS 受什么限制？
2. 为什么 P99 比平均延迟更重要？
3. 成功吞吐与总吞吐的区别？拒绝率应不应该算进 QPS？
4. 压测报告必须包含哪些信息才可复现？
5. 为什么回环微基准不能当容量评估？

## 原理与架构

- **负载模型**：并发用户数/线程数、每请求耗时、请求分布（读多写少/热点 key）、持续时间；开环 vs 闭环。
- **指标**：吞吐（成功 QPS）、错误率、延迟分位（P50/P95/P99/P999）、资源（CPU/内存/GC/连接池）。
- **尾部延迟**：排队、GC、锁竞争、下游抖动导致 P99 远高于 P50；平均会掩盖尾部。
- **压测类型**：基准（单接口微基准）、负载（预期峰值）、压力（找拐点）、稳定性（长时间）。
- **报告规范**：硬件、软件版本、数据量、负载、时长、原始输出、局限。
- **常见误区**：压测机与被压机同机、无数据预热、只看平均值、忽略错误、用短实验宣称生产容量。

```mermaid
flowchart LR
  P[压测计划] --> R[执行采集]
  R --> M[吞吐/分位/错误率/资源]
  M --> B{是否出现拐点?}
  B -->|是| C[定位瓶颈]
  B -->|否| G[加大负载]
```

## 源码定位

概念 + 实验；未引入 JMeter/Gatling。

## 最小实现

- E12 HTTP 微基准：64 并发客户端、3000 请求、服务端每请求 sleep 2ms、本机回环 → `success=3000 errors=0 errorRate=0.00% elapsedMs=1661 qps=1806.1 P50=12ms P95=21ms P99=1055ms`；环境 `java:21.0.12.1 os:Windows 11/amd64 cpus=16 maxMemoryMB=16344`。
- 报告见 [E12 验证](../../10-projects/project-04-performance-lab/e12-load-testing/verification.md)。

## 业务场景

- 适用：上线前容量验证、限流阈值标定、优化前后对比。
- 不适用：依赖未就绪时用压测替代功能测试；生产环境直接压测（需隔离/影子流量）。
- 规模：E12 为回环微基准，P99≈1000ms 是客户端排队尾部，不代表服务端能力，不是容量评估。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 压测机与被压机同机 | 结果失真 | 分离压测机 |
| 未预热 | 冷启动 JIT 拖低指标 | 预热后再计时 |
| 只看平均值 | 掩盖尾部 | 看 P99/P999 |
| 忽略错误率 | 虚高 QPS | 只统计成功吞吐 |
| 短实验下结论 | 误导容量规划 | 延长压测/多轮验证 |

## 性能

E12 数据：`qps=1806.1 P50=12ms P95=21ms P99=1055ms`（本机回环，3000 请求，64 并发，2ms 服务端处理）。P99 远高于 P95 体现排队尾部；不可写成生产 QPS 或 SLA。

## 方案权衡

| 方案 | 收益 | 代价 | 适用 |
|---|---|---|---|
| 微基准（E12 风格） | 快、可复现 | 不代表真实链路 | 单点机制验证 |
| 端到端压测（JMeter/Gatling） | 接近真实 | 需环境与数据 | 上线前容量 |
| 生产影子流量 | 最真实 | 复杂度高/风险 | 核心链路验证 |

## 项目映射

- E12：[e12-load-testing](../../10-projects/project-04-performance-lab/e12-load-testing/README.md)
- [交易项目](../../10-projects/project-01-trading-platform/README.md) T-P3 计划做下单链路压测（未开始）。
- 容量规划：[capacity-planning-basics](../capacity-planning/capacity-planning-basics.md)

## 验收

- 机器：`powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e02-e12.ps1`（E12），报告 PASS。
- 个人：能独立设计并写出一份含硬件/负载/指标/局限的压测报告。

## 演进与复盘

遗留：E12 为本机微基准，未做真实服务端端到端压测与长时间稳定性压测。
