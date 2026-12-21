# 项目一 T-P0 · 接口设计草案

> 状态：**draft**（未实现，未做契约 diff）。API 契约治理规则见 [跨领域专题](../../14-cross-domain/api-contract-governance.md)。

## 1. 约定

- 统一响应：`{"code":"0","message":"ok","data":...,"traceId":"..."}`；错误码集中定义（如 `2001 库存不足`、`2002 订单状态不允许`、`3001 重复请求`）。
- 幂等：写接口接受 `Idempotency-Key`（或 body `requestId`），服务端幂等表去重。
- 金额字符串/数字统一，禁止精度丢失；时间为 ISO-8601。
- 暂不做版本号前缀，T-P1 内部接口；对外暴露前按契约治理加 `/api/v1` 与兼容性检查。

## 2. 接口列表（最小）

| 方法 | 路径 | 说明 | 幂等 |
|---|---|---|---|
| GET | `/api/products?cursor=&size=` | 商品列表（游标分页） | 天然幂等 |
| GET | `/api/products/{skuId}` | 商品详情 | 天然幂等 |
| POST | `/api/cart/items` | 加购 | 否（数量累加） |
| POST | `/api/orders` | 下单（body: skuId, quantity, requestId） | 是（requestId） |
| GET | `/api/orders?cursor=&size=` | 我的订单列表 | 是 |
| GET | `/api/orders/{orderNo}` | 订单详情 | 是 |
| POST | `/api/payments/mock/pay` | 发起 Mock 支付 | 是（payNo） |
| POST | `/api/payments/callback` | 支付回调（重复/乱序/延迟） | 是（payNo） |
| POST | `/api/orders/{orderNo}/cancel` | 取消订单 | 是（状态机） |

## 3. 错误码（草案）

| code | 含义 |
|---|---|
| 0 | 成功 |
| 1001 | 参数校验失败 |
| 2001 | 库存不足 |
| 2002 | 订单状态不允许 |
| 2003 | 订单不存在 |
| 3001 | 重复请求（幂等处理中） |
| 4001 | 下游超时/不可用 |

## 4. 关键请求/响应示例（示意）

```json
POST /api/orders
{"skuId":1001,"quantity":1,"requestId":"req-123"}
→ 200 {"code":"0","data":{"orderNo":"...","payAmount":"99.00","payDeadline":"..."}}

POST /api/payments/callback
{"payNo":"pay-001","channelTradeNo":"ch-001","amount":"99.00","sign":"..."}
→ 200 {"code":"0"} // 重复回调也必须返回成功，让渠道停止重试
```

## 5. 契约与测试

- T-P1 用 Spring MockMvc/HTTP 集成测试覆盖成功、参数错误、库存不足、重复回调。
- OpenAPI/JSON Schema 未建；后续需要做破坏性变更检查（[契约治理](../../14-cross-domain/api-contract-governance.md) 目前为 draft）。

## 6. 关联

[PRD.md](PRD.md)、[ARCH.md](ARCH.md)、[TEST.md](TEST.md)。
