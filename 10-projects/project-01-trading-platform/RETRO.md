# 项目一 T-P0～T-P2 · 复盘记录

> 状态：T-P0/T-P1/T-P2 已实现并通过真实 MySQL 测试；T-P3 未开始。以下为已发生事项的复盘。

## T-P0 复盘

- 产物：PRD/ARCH/DB/API/TASK/TEST/BENCHMARK/DEPLOY/RETRO 草案；ADR-004（accepted）、ADR-005（accepted）、ADR-006（accepted）。
- 依赖离线构建前核对了 Maven 本地缓存（Spring Boot 3.2.5 / Spring 6.1.6 / JUnit 5.10.2 / MySQL Connector 8.3.0 / HikariCP 5.0.1）。

## T-P1 复盘

- 已实现：Spring Boot 3.2.5 + JDBC + MySQL 8 最小交易链路，真实 MySQL 8.0.45 上 11 项 JUnit 通过。
- 真实缺陷：游标分页用 `size+1` 判断下一页但未截断，返回 11 条 → `OrderService.page` 截断后重跑通过。
- 测试覆盖：100 并发抢 10 库存成功 10；相同 requestId 只生成 1 单；支付回调重复 10 次只有 1 次 PAID；金额不一致拒绝；已支付不可取消；取消释放库存；库存不足不生成订单；游标分页。

## T-P2 复盘（2026-12-22）

- 已实现：`OutboxDispatcher`（投递/重试/退避/死信）、`OutboxConsumer`（`consumed_event` 唯一键幂等）、`StockReserveExpiryService`（超时释放）、`ReconService`（对账差异）、`OutboxMaintenanceJob`（可选定时任务）。
- 新增表：`consumed_event`、`order_notification`、`recon_diff`。
- 真实缺陷：`StockReserveRepository.findExpired` 未查询 `order_no` 列，导致 `StockReserveExpiryService` 读为 null、过期预占无法取消订单与释放库存 → 补列后通过。该缺陷由 T-P2 测试暴露，印证了“故障/补偿路径必须有测试”。
- 测试设计坑：退避重试场景下 `next_retry_at` 被设置为未来时间，测试中需显式将 `next_retry_at` 置为过去模拟到期，否则第二次 dispatch 不会立即重投。
- 结果：新增 8 项故障测试通过；总计 `Tests run: 19, Failures: 0, Errors: 0`。
- ADR-004 在 T-P2 验证后由 proposed 更新为 accepted（Outbox + 幂等消费方案）。

## 下一步（T-P3）

1. 压测：下单链路与并发扣减，记录硬件/负载/成功吞吐/拒绝率/P50/P95/P99。
2. 限流/熔断/降级与故障注入（依赖不可用、Redis/MySQL 故障）。
3. 可观测性：指标、日志 traceId、告警。
4. 真实 MQ 接入需新 ADR，并评估是否做事务消息对比。

## 技术债（待还）

- Outbox 投递为日志 sink，未接真实 MQ；定时任务默认关闭，未在真实调度中验证。
- 未实现 Flyway（当前 Spring SQL init）；购物车接口未实现。
- `ReconService` 依赖 `CURDATE()`，跨天场景未测；对账差异仅记录未做自动修复。
- 无压测、无部署演练、无告警。

## 关联

[TASK.md](TASK.md)、[verification.md](verification.md)、[00-governance/quality-gates.md](../../00-governance/quality-gates.md)。
