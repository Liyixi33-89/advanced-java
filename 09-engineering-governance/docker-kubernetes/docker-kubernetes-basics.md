---
topic-id: docker-kubernetes-basics
stage: L-P5
status: draft
target-level: L4
evidence: theory
env: 概念专题；本机未使用 Docker/K8s 运行项目（测试走本机 JDK/MySQL）
prerequisites:
  - ../README.md
  - ../ci-cd/ci-cd-pipeline.md
updated: 2026-12-22
---

# 容器与 K8s：环境一致性与交付编排

## 学习目标

能解释容器（镜像/分层/隔离）与虚拟机区别，能写出基本的 Dockerfile 与 K8s 部署要素（Deployment/Service/ConfigMap/Probe/资源限制），能说明容器化在 CI/CD 与可移植性上的价值及运维复杂度。

## 前置检查

1. 容器与虚拟机的隔离层级区别？
2. 镜像分层（layer）如何影响构建速度与体积？
3. K8s 的 Pod/Deployment/Service 各自职责？
4. 什么时候用 ConfigMap/Secret？为什么不能把配置打进镜像？
5. 健康检查（liveness/readiness）为什么必须配？

## 原理与架构

- **容器**：共享宿主内核，隔离进程/文件系统/网络（namespace+cgroup）；镜像由只读层叠加，写时复制。
- **Dockerfile 要点**：用合适基础镜像；先 COPY 依赖清单再装依赖（利用缓存）；多阶段构建减小体积；非 root 运行；`.dockerignore`。
- **K8s 核心对象**：
  - Pod（最小调度单元，可含多容器）；
  - Deployment/ReplicaSet（副本、滚动更新、回滚）；
  - Service（稳定访问入口/负载均衡）；
  - Ingress（外部 HTTP 路由）；
  - ConfigMap/Secret（配置与密钥分离）；
  - liveness/readiness 探针、resources requests/limits、HPA。
- **发布**：滚动更新（RollingUpdate）逐步替换；回滚 `kubectl rollout undo`；配合 readiness 避免流量打入未就绪实例。
- **与 CI/CD**：构建镜像 → 推仓库 → 部署；镜像 tag 用 commit/版本而非 `latest`。
- **成本**：集群控制面与节点成本、运维学习曲线；小项目可能过度。

```mermaid
flowchart LR
  S[源码] --> B[Dockerfile 构建镜像]
  B --> R[镜像仓库]
  R --> K[K8s Deployment]
  K --> P[Pod/副本]
  P --> SV[Service/Ingress]
  CM[ConfigMap/Secret] --> P
```

## 源码定位

概念专题；仓库暂无 Dockerfile/helm/K8s 清单。

## 最小实现

- 当前交易项目在本机以 Java + 临时 MySQL 运行测试，**未容器化**；无 Dockerfile/Compose/K8s 清单。
- 配置项目 C-P0 规划部署方式（未实现），见 [配置项目 ARCH](../../10-projects/project-03-config-governance/ARCH.md)。

## 业务场景

- 适用：需要环境一致性、可移植、弹性伸缩、多实例部署的服务。
- 不适用：本地一次性脚本/学习项目（本机运行足够，容器化增加复杂度）。
- 规模：K8s 适合多服务/多环境；单机少量服务可用 Compose。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 镜像 tag 用 latest | 版本不可复现 | 固定版本/commit tag |
| 无健康探针 | 流量打入坏实例 | readiness/liveness |
| 配置打进镜像 | 改配置要重构建 | ConfigMap/Secret |
| 资源限制缺失 | 争抢/被驱逐 | requests/limits |
| 容器内存储数据 | 重建丢数据 | 外部存储/卷 |
| 镜像过大 | 构建/拉取慢 | 多阶段/精简基础镜像 |

## 性能

容器有少量开销（网络/存储驱动）；未实测，不写对比数据。

## 方案权衡

| 方案 | 收益 | 代价 | 适用 |
|---|---|---|---|
| 本机直接运行（当前） | 简单 | 环境差异 | 学习/单机 |
| Docker Compose | 环境一致、简单编排 | 单机为主 | 小规模多服务 |
| Kubernetes | 弹性/自愈/多环境 | 运维复杂度高 | 多服务生产 |
| 虚拟机 | 强隔离 | 重、启动慢 | 传统部署 |

## 项目映射

- [交易项目](../../10-projects/project-01-trading-platform/README.md)：可选容器化（未做）。
- [配置项目](../../10-projects/project-03-config-governance/ARCH.md)：C-P3 部署演练可评估容器化（未实现）。

## 验收

- 资产：draft（理论）。
- 个人：能写出基本 Dockerfile 要点与 K8s 部署要素，并说明探针/配置分离/回滚。

## 演进与复盘

遗留：未容器化任何项目；未做 K8s 部署与回滚演练。
