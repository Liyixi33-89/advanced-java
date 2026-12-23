# 项目三 C-P0 · 接口设计草案

> 状态：**draft**（下文认证要求对应当前实现，列表不是完整 OpenAPI）。契约治理见 [跨领域专题](../../14-cross-domain/api-contract-governance.md)。

## 1. 约定

- 统一响应 `{"code":"0","message":"ok","data":...,"traceId":"..."}`。
- 每个配置请求需要 HTTP Basic；请只通过可信 TLS 入口访问。通过外置 Spring 配置 `config.auth.users.<用户名>` 提供 BCrypt 哈希（成本 10～14；小写账号 ID）。无默认账号；不要提交哈希或明文密码。首位租户 `OWNER` 由数据库管理员审核后写入 `tenant_member`，账号仍需单独配置才能认证。
- 客户端在 POST 前用同一凭据 `GET /api/configs/csrf`，保留该响应的会话 Cookie，并在 POST 中携带 Basic 凭据、Cookie 和 `data.headerName: data.token`。401 表示未认证或凭据错误（请求若先被 CSRF 过滤器拦截，POST 可能为 403）；授权不足为 403（`2003`），CSRF 拒绝也为 403。
- `tenant/env/appName/namespace` 用于资源定位，不是身份。普通写请求中的旧 `operator` 字段会被忽略；成员新增请求中的 `operator` 是**目标成员**，不是请求者。`OWNER`／历史 `ADMIN` 只管理本人所属租户；`VIEWER` 可读取和监听。
- 长轮询使用 `appId` 时按该应用的真实租户授权；分批推进/中止只接受 `BATCH` ID，所属租户由数据库确定，不需要请求提供 `tenant` 或 `operator`。

## 2. 接口列表（最小）

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/api/configs` | 新增/更新配置项（生成草稿版本） |
| POST | `/api/configs/publish` | 发布当前草稿为版本 |
| GET | `/api/configs/versions` | 版本列表 |
| GET | `/api/configs/diff?from=&to=` | 两版本 Diff |
| POST | `/api/configs/rollback` | 回滚（以旧快照创建新版本） |
| POST | `/api/configs/listener` | 客户端长轮询（挂起 30s 或变更立即返回） |
| GET | `/api/configs/pull` | 客户端全量拉取（含 md5） |
| POST | `/api/configs/gray` | 灰度发布（IP/TAG/RATIO） |

## 3. 错误码（草案）

| code | 含义 |
|---|---|
| 0 | 成功 |
| 1001 | 参数校验失败 |
| 2001 | 应用/配置不存在 |
| 2002 | 版本不可变/状态不允许 |
| 2003 | 环境/租户隔离拒绝 |
| 3001 | 重复发布请求 |

## 4. 关键请求/响应示例（示意）

```json
POST /api/configs/listener
{"tenant":"default","env":"prod","appName":"order-svc","clientId":"10.0.0.5","md5":{"order.timeout":"a1b2"}}
→ 200 {"code":"0","data":{"changedKeys":["order.timeout"],"md5":{"order.timeout":"c3d4"}}}
```

## 5. 契约与测试

- C-P1 用 MockMvc/HTTP 测试覆盖环境隔离、版本不可变、diff、回滚、长轮询生效、快照兜底。
- SDK 客户端测试需覆盖配置中心不可达时使用本地快照。

## 6. 关联

[PRD.md](PRD.md)、[ARCH.md](ARCH.md)、[TASK.md](TASK.md)。
