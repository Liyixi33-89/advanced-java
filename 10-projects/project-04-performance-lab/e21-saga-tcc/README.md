# E21 · Saga 与 TCC 的对比实验

> 状态：**PASS**（真实 MySQL 8.0.45，三个独立服务库 e21_order / e21_stock / e21_pay；个人能力待评审）。

## 目标

对比两种分布式事务补偿模式，验证各自的**必答问题**：

| 断言 | 行为 |
|---|---|
| `sagaSuccess` | Saga 成功路径：order → stock → payment 全部成功 → 订单 CONFIRMED、库存预占 10、支付 PAID |
| `sagaCompensate` | Saga 失败路径：payment 失败 → 逆序补偿（释放库存、取消订单）→ 订单 CANCELLED、库存预占 0 |
| `compensationIdempotent` | 补偿幂等：重复释放库存两次结果不变（reserved 仍 0） |
| `tccSuccess` | TCC 成功路径：Try（预占）→ Confirm（确认）→ 订单/库存/支付均 CONFIRMED |
| `tccCancel` | TCC 失败路径：Cancel 释放预占 → 库存预占 0、确认 0、支付预占 0 |
| `emptyRollback` | **空回滚**：对从未 Try 的服务执行 Cancel 被幂等忽略，不报错、不改变数据 |
| `suspension` | **悬挂**：Cancel 先执行后，迟到的 Try 被拒绝（否则资源被预占无法释放） |

## 运行方式

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e21-saga-tcc.ps1
```

依赖临时 MySQL（13306）与 `~/.m2` 的 mysql-connector-j 8.3.0；不可达时 `BLOCKED` 退出 2。

## 结论（Saga vs TCC）

| 维度 | Saga | TCC |
|---|---|---|
| 思路 | 正向执行 + 反向补偿 | Try 预占 → Confirm 提交 / Cancel 释放 |
| 资源锁 | 无预留，补偿撤销 | 有预占（隔离性更好） |
| 补偿语义 | 「反向操作」（取消订单/退库存），需幂等 | Cancel 释放预占，需处理空回滚与悬挂 |
| 隔离性 | 差（中间态可见） | 中（预占态可见，但不会被他人使用） |
| 适用 | 长流程、业务可补偿（订单/物流） | 资源预占明确（库存/额度/券） |
| 代价 | 补偿逻辑需覆盖所有失败路径 | Try/Confirm/Cancel 三套接口 + 幂等/悬挂处理 |

**两者都只是最终一致**，都需业务幂等；TCC 的「空回滚 + 悬挂」是它比 Saga 多出来的两个必答题（本实验已覆盖）。

## 边界

- 单机 MySQL、三个独立库模拟三个服务；**无真实网络分区**、无并发冲突与隔离级别实验。
- 未做 TCC 长时间未 Confirm 的超时补偿调度、未做 Saga 编排器持久化状态机。
- 结果只证明机制在本机可复现，不代表生产可用性。
- 实际输出见 [verification.md](verification.md)。
