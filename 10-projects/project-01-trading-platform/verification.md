# 交易项目 T-P1 验证报告

> 状态：**T-P1 最小链路资产 PASS**（真实 MySQL 测试通过），个人能力待评审。不是压测/高可用/生产验收。

## 环境与版本（2026-12-22）

| 项 | 值 |
|---|---|
| JDK | Temurin 21.0.12.1 |
| Maven | 3.9.14 |
| Spring Boot | 3.2.5（parent，本地 m2 已核对） |
| Spring Framework | 6.1.6 |
| MySQL Server | 8.0.45（临时实例 127.0.0.1:13306，datadir 位于 `.session_tmps`，不碰系统服务） |
| MySQL Connector/J | 8.3.0（Boot 管理版本） |
| HikariCP | 5.0.1 |
| JUnit Jupiter | 5.10.2（Boot test 管理） |
| 数据库 | `trading_test`（测试清理后重建数据） |

## 测试命令

```powershell
# 需本地 MySQL 13306 可连（或设置 TEST_DB_URL）
mvn -o -B -f 10-projects/project-01-trading-platform/pom.xml test
```

## 实现覆盖（T-P1 最小范围）

- `order`、`order_item`、`stock`、`stock_reserve`、`payment`、`payment_callback_log`、`outbox_event`、`idempotent_record`、`sku`、`product` 表（`src/main/resources/db/schema.sql`）。
- 库存条件更新 `UPDATE stock SET available=available-?, locked=locked+? WHERE sku_id=? AND available>=?`，防超卖。
- 下单：幂等记录 `(biz_type,biz_key)` 唯一索引、SKU 校验、库存预占、订单+Outbox 本地事务、重复 requestId 返回首次订单。
- 订单状态机：`CREATED(10) -> PAID(20) / CANCELLED(90)`；PAID/CANCELLED 终态，非法流转抛 `2002`。
- Mock 支付 + 回调：金额校验、重复回调返回 `DUPLICATE_OK`、状态机前置、库存预占确认、OrderPaid Outbox 事件。
- 取消订单释放库存/预占；游标分页按 `user_id + id`。

## 实际结果

```text
Tests run: 3, Failures: 0, Errors: 0, Skipped: 0 -- dev.growth.trading.domain.OrderStatusTest
Tests run: 8, Failures: 0, Errors: 0, Skipped: 0 -- dev.growth.trading.TradingServiceIntegrationTest
Tests run: 11, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

集成测试覆盖：100 并发抢 10 库存成功 10；重复下单 requestId 只生成 1 单；支付回调重复 10 次只有 1 次 PAID 且回调日志 10 条；金额不一致拒绝且库存/状态不变；已支付订单不可取消；取消释放库存；库存不足不生成订单；游标分页返回正确条数。

## 局限与未完成（T-P2/T-P3）

- 尚未实现 Outbox 投递器/重试/死信（当前只写入 outbox 表，无投递消费）。
- 未实现预占超时释放定时任务、对账脚本、故障注入。
- 支付回调仅做 Mock 校验，无签名验签；未做真实渠道。
- 未做压测（BENCHMARK 仍为计划）；未做限流/熔断/降级与可观测性。
- 测试使用真实 MySQL 8.0.45 临时实例；CI 需 MySQL service（见 `.github/workflows/java-build.yml` 的 trading-platform job）。

## 关联

[TASK.md](TASK.md)、[TEST.md](TEST.md)、[DB.md](DB.md)、[ARCH.md](ARCH.md)。
