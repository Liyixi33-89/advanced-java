# 项目一 T-P0 · 架构设计草案

> 状态：**draft**。未实现、未验证；不冒称可上线。机制正文链接到 02/03/04，不复制。

## 1. 最小架构（T-P1 起点）

```mermaid
flowchart LR
  Client[客户端/测试脚本] --> API[交易服务 HTTP API]
  API --> DB[(MySQL: 商品/订单/库存/Outbox)]
  API --> MQ[(消息队列: 事件)]
  MQ --> Consumer[消费端: 库存/订单状态]
  Consumer --> DB
```

**T-P0 采用模块化单体**：一个服务内按 domain/application/infrastructure 分层，先不拆微服务；后续按 ADR-005 再评估拆分。

## 2. 模块边界

| 模块 | 职责 | 数据 |
|---|---|---|
| product | 商品/SKU/价格/库存配置 | product, sku, stock |
| cart | 购物车 | cart_item |
| order | 下单、状态机、查询 | order, order_item, outbox |
| stock | 预占/扣减/释放 | stock, stock_reserve |
| payment | Mock 支付、回调 | payment, callback_log |

## 3. 核心链路（T-P1）

```mermaid
sequenceDiagram
  participant C as 客户端
  participant O as 订单服务
  participant S as 库存服务
  participant DB as MySQL
  C->>O: 创建订单(幂等键)
  O->>S: 预占库存(条件更新)
  S-->>O: 成功/库存不足
  alt 成功
    O->>DB: 本地事务: 写订单 + Outbox(OrderCreated)
    O-->>C: 订单号
  else 库存不足
    O-->>C: 2001 库存不足
  end
```

**关键决策**：库存扣减用 DB 条件更新（`WHERE available >= qty`），不用本地锁；跨服务一致性用 Outbox + 消费幂等（见 ADR-004）。

## 4. 部署（计划，未验证）

单实例 Docker + MySQL（T-P1）；压测/高可用阶段再引入 Redis/消息队列/MQ 多实例。具体版本见 [版本政策](../../00-governance/version-policy.md) 与 ADR-004。

## 5. 边界与风险

- 单体先跑通正确性，微服务拆分需 ADR 支撑，不为展示技术提前拆。
- 未做容量评估；压测报告需实测硬件与负载，不引用示例数字。
- 跨服务最终一致存在短暂不一致，需对账/补偿（T-P2）。

## 6. 关联

- [DB.md](DB.md) 数据模型
- [API.md](API.md) 接口草案
- [ADR-004](../../decisions/ADR-004-transaction-consistency.md) 一致性方案
- [TASK.md](TASK.md) 实施任务
