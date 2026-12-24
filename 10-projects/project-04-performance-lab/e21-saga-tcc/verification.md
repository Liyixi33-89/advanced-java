# 验证报告：E21 · Saga 与 TCC 的对比实验

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-24 |
| 状态 | PASS（资产；个人待评审） |
| 环境 | Windows 11 / amd64；Temurin OpenJDK 21.0.12.1；MySQL 8.0.45（临时实例 13306，三个库 e21_order / e21_stock / e21_pay）；mysql-connector-j 8.3.0 |
| 命令 | `powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e21-saga-tcc.ps1` |
| 入口 | `lab.saga.SagaTccLab` |

## 断言结果（原始输出）

```text
ASSERT sagaSuccess OK order=CONFIRMED reserved=10 pay=PAID
ASSERT sagaCompensate OK order=CANCELLED reserved=0
ASSERT compensationIdempotent OK first=0 afterTwice=0
ASSERT tccSuccess OK order=CONFIRMED reserved=10 confirmed=10 pay=CONFIRMED
ASSERT tccCancel OK stockReserved=0 stockConfirmed=0 payReserved=0
ASSERT emptyRollback OK stockReserved=0
ASSERT suspension OK lateTryAccepted=false reserved=0
RESULT PASS E21
E21 exit=0
```

## 结论

- Saga：正向三步成功 → CONFIRMED；失败后逆序补偿 → CANCELLED + 库存 0；重复补偿幂等；
- TCC：Try/Confirm 成功 → 三资源均确认；失败 Cancel 释放预占；
- 空回滚：未 Try 时 Cancel 幂等忽略（不报错）；
- 悬挂：Cancel 先于 Try 执行后，迟到的 Try 被拒（`lateTryAccepted=false`，reserved 保持 0）。

## 过程中修复的问题

1. `confirmOrder(1)` 调用缺少状态参数（编译错误）→ 改为 `confirmOrder(1, "CONFIRMED")`；
2. `tryReserveStock` 初版用 `ON DUPLICATE KEY UPDATE ... IF(cancelled=0, ...)` 逻辑绕，改为显式先查 `cancelled` 再决定插入/拒绝/预占。

## 局限

单机 MySQL 三库模拟；未做真实网络分区、并发冲突、TCC 超时补偿调度、Saga 状态机持久化。
