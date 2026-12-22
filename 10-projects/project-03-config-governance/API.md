# 项目三 C-P0 · 接口设计草案

> 状态：**draft**（未实现，未做契约 diff）。契约治理见 [跨领域专题](../../14-cross-domain/api-contract-governance.md)。

## 1. 约定

- 统一响应 `{"code":"0","message":"ok","data":...,"traceId":"..."}`。
- 环境/租户通过路径或请求头指定，服务端必须校验隔离（不能查到其他 env 的 app）。
- 写配置接口需操作人身份（简化可用请求头 `X-Operator`）。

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
| POST | `/api/releases/gray` | 灰度发布（IP/TAG/RATIO） |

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
