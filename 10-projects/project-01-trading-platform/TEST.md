# 项目一 T-P0～T-P2 · 测试策略与现状

> 状态：T-P1/T-P2 测试已实现并在真实 MySQL 8.0.45 上通过（19 项）；T-P3 未开始。

## 测试分层

| 层 | 工具 | 范围 | 状态 |
|---|---|---|---|
| 单元测试 | JUnit 5（test scope） | 状态机、库存扣减、幂等逻辑、金额计算 | 已实现（OrderStatusTest 3 项） |
| 集成测试 | 真实 MySQL（临时实例）+ HTTP | 下单→支付→订单状态，重复回调 | 已实现（TradingServiceIntegrationTest 8 项） |
| 故障/补偿测试 | 真实 MySQL + 故障 Sink | Outbox 重试/死信/重复消费/超时释放/对账 | 已实现（TradingOutboxFaultTest 8 项） |
| 并发测试 | 线程池/脚本 | 100 并发抢 10 库存，0 超卖 | 已实现（单元测试内） |
| 压测 | JMeter/脚本 | 吞吐/P99 | 未开始（T-P3） |

## 最小用例清单

| # | 场景 | 期望 | 状态 |
|---|---|---|---|
| T1 | 正常下单 + Mock 支付 | 订单 CREATED → PAID，库存预占转扣减 | 已测 |
| T2 | 100 并发抢 10 件库存 | 成功 10，其余库存不足，available 不为负 | 已测 |
| T3 | 同一 requestId 下单 5 次 | 只创建 1 个订单 | 已测 |
| T4 | 支付回调重复 10 次 | 订单只变一次 PAID，回调日志记录 | 已测 |
| T5 | 支付回调金额不一致 | 拒绝并记录异常 | 已测 |
| T6 | 非法状态流转（已取消再支付） | 拒绝 | 已测 |
| T7 | 未支付超时 | 订单取消，库存释放 | 已测（T-P2） |
| T8 | 订单列表游标分页 | 返回正确条数 | 已测（EXPLAIN 见 E08） |
| T9 | Outbox 投递失败重试/死信 | 5 次后 status=3 | 已测（T-P2） |
| T10 | 同一 event_id 重复消费 | 只产生 1 条通知 | 已测（T-P2） |
| T11 | 对账差异 | 写入 recon_diff 且重复执行幂等 | 已测（T-P2） |

## 负样本要求

每个故障测试均有失败注入（`FaultyMessageSink` 故意失败/异常）。状态机有非法流转负样本。

## 运行

```powershell
mvn -o -B -f 10-projects/project-01-trading-platform/pom.xml test
```

## 当前证据

- 19 项 JUnit（3 状态机 + 8 集成/并发 + 8 故障/补偿），见 [verification.md](verification.md)。
- 机制层证据：E01/E02/E08/E11 等见 [性能实验室](../project-04-performance-lab/README.md)。

## 关联

[PRD.md](PRD.md)、[API.md](API.md)、[TASK.md](TASK.md)。
