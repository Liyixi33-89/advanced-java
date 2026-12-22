# 项目一 T-P0/T-P1 · 可执行任务清单

> 状态：**draft**（T-P0 部分完成，T-P1 未开始）。每项需附验证命令/证据，不能只勾选。

## T-P0（当前）

- [x] PRD 范围与用户故事草案（[PRD.md](PRD.md)）
- [x] 架构草案（[ARCH.md](ARCH.md)）
- [x] DB 草案（[DB.md](DB.md)）
- [x] API 草案（[API.md](API.md)）
- [x] ADR-004/005/006（proposed）
- [ ] ADR-006 版本确认（需实现前核对兼容矩阵）
- [ ] T-P0 评审记录（Gate 通过）

## T-P1（最小链路已落地，2026-12-22 真实 MySQL 测试通过）

- [x] 工程骨架（Spring Boot 3.2.5、JDK 21、依赖锁定）
- [x] 建表脚本 `src/main/resources/db/schema.sql`（product/sku/stock/order/payment/outbox/idempotent）
- [x] 商品与库存条件更新（防超卖）实现
- [x] 下单链路：校验 → 预占 → 订单+Outbox 本地事务
- [x] 订单状态机（CREATED/PAID/CANCELLED）
- [x] Mock 支付 + 回调幂等（重复/金额校验）
- [x] 订单查询游标分页 + 索引
- [x] 最小测试：并发扣减、重复回调、状态非法、分页（11 项 JUnit PASS）
- [ ] Flyway 迁移（当前用 Spring SQL init，Flyway 版本待确认）

## T-P2（未开始）

- [ ] Outbox 投递器 + 重试 + 死信
- [ ] 消费端幂等（event_id）
- [ ] 预占超时释放任务
- [ ] 对账脚本（订单/库存/支付）
- [ ] 故障注入：投递失败、重复投递、消费宕机

## T-P3（未开始）

- [ ] 压测脚本与报告（含硬件/负载/吞吐/P99/拒绝率）
- [ ] 限流/熔断/降级演练
- [ ] 可观测性（指标/日志/traceId）

## T-P4（未开始）

- [ ] 复盘与答辩（学习者证据）

## 明确不做（本阶段）

前端页面、真实支付渠道、搜索推荐、多币种；微服务拆分需 ADR。
