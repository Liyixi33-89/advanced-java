---
topic-id: nacos-config-listener
stage: L-P3
status: draft
target-level: L4
evidence: theory
env: 概念专题；本机未安装 Nacos；配置项目 C-P1 规划长轮询实现
prerequisites:
  - ../README.md
  - ../../10-projects/project-03-config-governance/PRD.md
updated: 2026-12-22
---

# Nacos 配置中心：长轮询推送与客户端监听

## 学习目标

能解释 Nacos 配置的「长轮询 + 客户端定时拉取」组合如何接近实时推送，能说明 `Listener`/`@NacosValue`/`@RefreshScope` 的刷新机制、本地快照兜底与集群一致性边界。

## 前置检查

1. Nacos 配置变更后客户端多久感知？为什么不是纯轮询？
2. 长轮询请求在服务端如何「挂起」而不占线程？
3. 变更通知可能丢失吗？客户端如何兜底（md5 对比 + 定时拉取）？
4. 客户端本地快照（文件）的作用是什么？
5. Nacos 集群中配置写的是 DB 还是内存？如何保证各节点读到最新？

## 原理与架构

- **客户端模型**：SDK 启动时拉取全量配置 + 注册 `Listener`；之后发起长轮询（`/v1/cs/configs/listener`，带 `Listening-Configs` md5 集合）。
- **服务端长轮询**：比较 md5，有变更立即返回；无变更挂起（Nacos 用 Servlet 3.0 异步 `DeferredResult`，默认 30s 超时），不占 Tomcat 线程。
- **变更通知**：配置发布后服务端触发 `LocalDataChangeEvent` → 唤醒本地挂起请求；集群节点通过 DB 轮询/JRAFT（Nacos 2.x 改用 gRPC 长连接）感知并广播到连接节点。
- **md5 对比与定时拉取**：客户端收到响应后对比 md5 拉取新配置；另有定时（如 5s）全量/增量拉取兜底，防止通知丢失。
- **本地快照**：客户端写入本地文件（`~/.nacos/config` 或指定目录），配置中心不可用时启动仍可用。
- **2.x 变化**：Nacos 2.x 用 gRPC 长连接替代 HTTP 长轮询，有连接注册/健康检测/推送。

```mermaid
sequenceDiagram
  participant C as Nacos Client
  participant S as Config Server
  participant DB as MySQL
  C->>S: HTTP/gRPC 长轮询(md5集合)
  S->>S: 无变更则挂起(异步)
  Admin->>DB: 发布新配置
  DB-->>S: 变更感知
  S-->>C: 返回变更 key + 新 md5
  C->>S: 拉取新配置
  C->>C: 更新本地缓存/快照 + 回调 Listener
```

## 源码定位

概念专题；未安装 Nacos、未核对源码（版本待选型，遵循版本政策）。

## 最小实现

- 配置项目 C-P1 规划自研长轮询（`AsyncContext` + Redis Pub/Sub），参考此机制但**不宣称实现 Nacos**；见 [配置项目 PRD](../../10-projects/project-03-config-governance/PRD.md)。
- 当前无 Nacos 实验。

## 业务场景

- 适用：动态开关、限流阈值、黑白名单、路由规则、多环境配置。
- 不适用：需要强一致同步读取且容忍不了秒级延迟的场景（需配合本地缓存/兜底）。
- 规模：客户端数 × 配置数决定长轮询并发；2.x 用长连接降低连接开销。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 配置中心不可用 | 新配置推不下去 | 本地快照兜底，服务不阻塞 |
| 通知丢失 | 客户端用旧配置 | 定时拉取 + md5 对比 |
| 发布错误配置 | 全量故障 | 灰度/审核/回滚 |
| 客户端大量重连 | 服务端压力 | 连接数限流/退避重连 |
| 集群节点不一致 | 读到旧值 | 依赖 DB/JRAFT 一致 + 本地缓存刷新 |
| 长轮询挂起泄露 | 线程/内存耗尽 | 异步不占线程 + 超时清理 |

## 性能

未实测。长轮询在无变更时几乎无流量（挂起保持连接），有变更时秒级生效；2.x gRPC 降低连接数。

## 方案权衡

| 方案 | 实时性 | 复杂度 | 运维 | 适用 |
|---|---|---|---|---|
| Nacos 2.x（gRPC 推送） | 高 | 中（需集群+DB） | 需维护 | 通用配置中心 |
| 纯定时轮询 | 低（取决于间隔） | 低 | 简单 | 少量配置/非实时 |
| HTTP 长轮询自研 | 中～高 | 中 | 自建 | 学习/轻量 |
| ZooKeeper watch | 高 | 需 ZK | 较重 | 已有 ZK 生态 |

## 项目映射

- [配置项目](../../10-projects/project-03-config-governance/PRD.md) C-P1：配置 CRUD、版本、长轮询、客户端快照（规划，未实现）。

## 验收

- 资产：draft（理论）。
- 个人：能描述 Nacos 长轮询/推送流程并解释通知丢失与本地快照兜底。

## 演进与复盘

遗留：未安装 Nacos 做真实实验；版本与部署方式需在配置项目 C-P1 做 ADR。
