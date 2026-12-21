# 项目一 T-P0 · 数据库设计草案

> 状态：**draft**（未建库，未运行迁移）。以 MySQL 8.0 为候选基线，最终以 ADR 确认。

## 1. 表清单

| 表 | 用途 |
|---|---|
| `product` | 商品（名称、状态） |
| `sku` | SKU（价格、规格快照、状态） |
| `stock` | 库存（sku_id, available, locked, version） |
| `stock_reserve` | 库存预占记录（reserve_no 幂等、状态、expire_at） |
| `cart_item` | 购物车 |
| `order` | 订单（order_no, user_id, amount, status, pay_deadline, version） |
| `order_item` | 订单行快照（sku_name/spec/price 冗余） |
| `payment` | 支付单（pay_no, order_no, channel, amount, status, channel_trade_no） |
| `payment_callback_log` | 回调原文（排查/对账） |
| `outbox_event` | 事件（event_id 唯一、status、retry_count、next_retry_at） |
| `idempotent_record` | 幂等记录（biz_type,biz_key 唯一、status、result_json） |

## 2. 关键 DDL（草案，未执行）

```sql
CREATE TABLE stock (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  sku_id BIGINT NOT NULL,
  available INT NOT NULL,
  locked INT NOT NULL DEFAULT 0,
  version INT NOT NULL DEFAULT 0,
  UNIQUE KEY uk_sku (sku_id)
) ENGINE=InnoDB;

-- 条件更新防超卖（T-P1 核心）
-- UPDATE stock SET available = available - ?, locked = locked + ?, version = version + 1
-- WHERE sku_id = ? AND available >= ?;

CREATE TABLE `order` (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  order_no VARCHAR(40) NOT NULL,
  user_id BIGINT NOT NULL,
  pay_amount DECIMAL(12,2) NOT NULL,
  status TINYINT NOT NULL,
  pay_deadline DATETIME(3) NOT NULL,
  version INT NOT NULL DEFAULT 0,
  UNIQUE KEY uk_order_no (order_no),
  KEY idx_user_created (user_id, created_at)
) ENGINE=InnoDB;

CREATE TABLE outbox_event (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  event_id VARCHAR(48) NOT NULL,
  aggregate_type VARCHAR(32) NOT NULL,
  aggregate_id VARCHAR(48) NOT NULL,
  event_type VARCHAR(64) NOT NULL,
  payload JSON NOT NULL,
  status TINYINT NOT NULL DEFAULT 0,
  retry_count INT NOT NULL DEFAULT 0,
  next_retry_at DATETIME(3) NULL,
  UNIQUE KEY uk_event_id (event_id),
  KEY idx_status_retry (status, next_retry_at)
) ENGINE=InnoDB;

CREATE TABLE idempotent_record (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  biz_type VARCHAR(32) NOT NULL,
  biz_key VARCHAR(128) NOT NULL,
  status TINYINT NOT NULL,
  result_json JSON NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  UNIQUE KEY uk_type_key (biz_type, biz_key)
) ENGINE=InnoDB;
```

## 3. 约束与原则

- 金额 DECIMAL(12,2)，禁止 float/double。
- 订单行冗余下单时商品名/规格/单价，商品改价不影响历史订单。
- 订单状态变更走状态机，并写状态日志（T-P1 可先只留表）。
- 索引按查询模式：订单按 user_id+created_at（游标分页），Outbox 按 status+next_retry_at。
- 迁移用 Flyway 版本脚本（T-P1 建 `V1__init.sql`）。

## 4. 数据量与分片

T-P1 单库单表；订单超千万再按 user_id 分片（E08 已验证索引/深分页思路）。分片方案需单独 ADR。

## 5. 关联

[ARCH.md](ARCH.md)、[ADR-004](../../decisions/ADR-004-transaction-consistency.md)、[MySQL 索引正文](../../03-database-architecture/mysql/index-optimization/index-explain-deep-pagination.md)。
