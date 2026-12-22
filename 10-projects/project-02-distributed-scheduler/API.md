# 项目二 S-P0 · 接口设计草案

> 状态：**draft**（未实现，未做契约 diff）。API 契约治理见 [跨领域专题](../../14-cross-domain/api-contract-governance.md)。

## 1. 约定

- 统一响应 `{"code":"0","message":"ok","data":...,"traceId":"..."}`；错误码集中定义。
- 所有写接口携带 `fence_token`（仅 Leader 可写）或校验调用方角色。
- 任务幂等键：`exec_id`（`jobKey + plannedFireTime + shardIndex` 生成）。

## 2. 接口列表（最小）

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/api/jobs` | 创建任务 |
| GET | `/api/jobs` | 任务列表 |
| POST | `/api/jobs/{jobKey}/pause` | 暂停任务 |
| POST | `/api/jobs/{jobKey}/trigger` | 手动触发 |
| GET | `/api/jobs/{jobKey}/executions` | 执行记录查询 |
| POST | `/api/internal/heartbeat` | Worker 心跳（workerId/address） |
| POST | `/api/internal/claim` | Worker 领取任务（需租约） |
| POST | `/api/internal/report` | Worker 回报执行结果 |

## 3. 错误码（草案）

| code | 含义 |
|---|---|
| 0 | 成功 |
| 1001 | 参数校验失败 |
| 2001 | 任务不存在 |
| 2002 | 任务状态不允许 |
| 3001 | 重复请求（幂等） |
| 4001 | 非 Leader/租约失效（拒绝写） |
| 4002 | 旧 fence_token 被拒绝 |

## 4. 关键响应示例（示意）

```json
POST /api/internal/report
{"execId":"...","workerId":"w-1","status":"SUCCESS","errorMsg":""}
→ 200 {"code":"0","data":"OK"}
```

## 5. 契约与测试

- S-P1 用 MockMvc/HTTP 集成测试覆盖创建任务、暂停、触发、心跳、领取、结果回报、旧 token 被拒。
- OpenAPI/JSON Schema 未建（同交易项目）。

## 6. 关联

[PRD.md](PRD.md)、[ARCH.md](ARCH.md)、[TASK.md](TASK.md)。
