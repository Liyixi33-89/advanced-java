# 项目三 C-P0 · 架构设计草案

> 状态：**draft**（未实现、未验证；不冒称可上线）。机制正文链接到 05/14，不复制。

## 1. 最小架构（C-P1 起点）

```mermaid
flowchart LR
  Admin[控制台/API] --> Server[配置中心实例 1..N]
  Server --> DB[(MySQL: 配置/版本/快照/审计)]
  Server --> Redis[(Redis Pub/Sub 变更广播)]
  Client[业务客户端 SDK] -->|长轮询| Server
  Client --> Local[(本地快照)]
```

## 2. 模块边界

| 模块 | 职责 | 数据 |
|---|---|---|
| config | 配置项、环境/命名空间隔离 | app_config / config_item |
| version | 版本、快照、diff、回滚 | config_version / config_snapshot |
| listener | 长轮询接入、挂起请求注册表、唤醒 | 内存挂起队列 |
| notify | 跨实例变更广播（Redis Pub/Sub） | Redis channel |
| release | 灰度/分批/自动回滚 | release_record |
| audit | 操作审计（只追加） | audit_log |

## 3. 核心链路（C-P1）

```mermaid
sequenceDiagram
  participant C as SDK
  participant S as ConfigServer
  participant DB as MySQL
  participant R as Redis
  C->>S: POST /config/listener (md5集合, 30s挂起)
  S->>S: 先查一次；无变更则注册挂起（double-check）
  Note over Admin: 运维发布新版本
  Admin->>DB: 写 config_snapshot + 更新 config_item
  Admin->>R: PUBLISH config:changed
  R-->>S: 所有实例收到 → 唤醒本地挂起请求（md5 对比）
  S-->>C: changedKeys + 新 md5
  C->>DB: 拉取变更 → 更新 Environment → 原子写本地快照
```

## 4. 关键决策

- **长轮询而非纯轮询**：变更即时返回，且不占 Tomcat 线程（`AsyncContext`）。
- **客户端容错优先**：本地快照 → 异步拉远端 → 长轮询；配置中心宕机不阻塞启动/运行。
- **回滚=新建版本**：已发布版本不可变，保证审计可追溯。
- **跨实例广播**：客户端挂在 A 实例、变更在 B 实例发布，靠 Redis Pub/Sub 通知所有实例。

## 5. 部署（计划，未验证）

C-P1 可单实例 + 本地 MySQL/Redis 先跑通语义；C-P3 再评估多实例与压测。配置中心不可用时必须降级为本地快照（不能用强依赖阻塞业务）。

## 6. 边界与风险

- 未做容量评估；长轮询连接数与线程数需实测。
- Redis 不可用时跨实例广播失效，需降级/告警（C-P2/C-P3 验证）。
- 不重写 Nacos 协议，不宣称兼容。

## 7. 关联

[PRD.md](PRD.md)、[DB.md](DB.md)、[API.md](API.md)、[TASK.md](TASK.md)、[05/middleware](../../05-middleware-architecture/README.md)。
