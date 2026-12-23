# 项目三：统一配置中心与服务治理平台

> 状态：**C-P1 有历史验证，C-P2 已验证 HTTP 认证和租户资源授权**；发布并发、客户端认证联调和追赶未闭环。C-P3 尚无验证。见 [verification.md](verification.md)。

## C-P0 产物索引

| 产物 | 文件 | 状态 |
|---|---|---|
| PRD | [PRD.md](PRD.md) | draft |
| 架构 | [ARCH.md](ARCH.md) | draft |
| 数据库 | [DB.md](DB.md) | 设计稿；实现版 DDL 已用于历史 MySQL 验证 |
| API | [API.md](API.md) | draft |
| TASK | [TASK.md](TASK.md) | C-P1/C-P2 实装与待补项 |
| 验证 | [verification.md](verification.md) | 区分历史证据与当前本地全量回归 |
| ADR | [ADR-006](../../decisions/ADR-006-project-tech-stack.md)、[ADR-010](../../decisions/ADR-010-config-tenant-access.md) | 认证和租户授权方案待评审；Redis 版本待选型 |

配置接口不再接受匿名拉取或写入；账号、首位租户 OWNER 与 POST 令牌配置见 [API.md](API.md)。旧交易配置拉取客户端本轮未迁移，接入前必须补齐认证。

## 考察重点

平台化设计、动态配置、灰度发布、可观测性与多租户治理。对应 [工程治理](../../09-engineering-governance/README.md)与稳定性域。

## 前置

- 调度项目闭环完成（不并行启动）
- L-P4 架构与高可用专题达到目标等级
- 版本与组件选型做 ADR

## 阶段划分（C-Pn）

| 阶段 | 内容 | 产物 |
|---|---|---|
| C-P0 | 多租户模型与边界、ADR | architecture、adr |
| C-P1 | 配置版本、长轮询与推送 | implementation、test-cases |
| C-P2 | 灰度、回滚与 SDK 安全 | failure-analysis |
| C-P3 | 可观测性与容量 | benchmark-report |
| C-P4 | 答辩与复盘 | interview-questions、retrospective |

## 验收

按 [质量 Gate](../../00-governance/quality-gates.md)。特有断言：配置变更可追溯、灰度可回滚、客户端鉴权与降级路径明确。历史草案见 [存档](../../docs/advanced-java/03-统一配置中心与服务治理平台.md)，仅参考。
