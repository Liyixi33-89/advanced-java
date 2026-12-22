-- T-P1 交易项目最小表结构（MySQL 8.0）。与 DB.md 对齐，金额使用 DECIMAL。
CREATE TABLE IF NOT EXISTS product (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  name VARCHAR(200) NOT NULL,
  status TINYINT NOT NULL DEFAULT 1,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS sku (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  product_id BIGINT NOT NULL,
  sku_name VARCHAR(200) NOT NULL,
  spec_json VARCHAR(500) NOT NULL DEFAULT '{}',
  price DECIMAL(12,2) NOT NULL,
  status TINYINT NOT NULL DEFAULT 1,
  KEY idx_sku_product (product_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS stock (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  sku_id BIGINT NOT NULL,
  available INT NOT NULL,
  locked INT NOT NULL DEFAULT 0,
  version INT NOT NULL DEFAULT 0,
  UNIQUE KEY uk_stock_sku (sku_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS stock_reserve (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  reserve_no VARCHAR(48) NOT NULL,
  order_no VARCHAR(40) NOT NULL,
  sku_id BIGINT NOT NULL,
  quantity INT NOT NULL,
  status TINYINT NOT NULL COMMENT '1=预留 2=扣减 3=释放',
  expire_at DATETIME(3) NOT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  UNIQUE KEY uk_reserve_no (reserve_no),
  KEY idx_reserve_order (order_no),
  KEY idx_reserve_status_expire (status, expire_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS cart_item (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  user_id BIGINT NOT NULL,
  sku_id BIGINT NOT NULL,
  quantity INT NOT NULL,
  UNIQUE KEY uk_cart_user_sku (user_id, sku_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `order` (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  order_no VARCHAR(40) NOT NULL,
  user_id BIGINT NOT NULL,
  pay_amount DECIMAL(12,2) NOT NULL,
  status TINYINT NOT NULL COMMENT '10=CREATED 20=PAID 90=CANCELLED',
  pay_deadline DATETIME(3) NOT NULL,
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  UNIQUE KEY uk_order_no (order_no),
  KEY idx_order_user_created (user_id, created_at),
  KEY idx_order_status_deadline (status, pay_deadline)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS order_item (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  order_no VARCHAR(40) NOT NULL,
  sku_id BIGINT NOT NULL,
  sku_name VARCHAR(200) NOT NULL,
  spec_json VARCHAR(500) NOT NULL DEFAULT '{}',
  unit_price DECIMAL(12,2) NOT NULL,
  quantity INT NOT NULL,
  amount DECIMAL(12,2) NOT NULL,
  KEY idx_item_order (order_no),
  KEY idx_item_sku (sku_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS payment (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  pay_no VARCHAR(48) NOT NULL,
  order_no VARCHAR(40) NOT NULL,
  channel VARCHAR(20) NOT NULL,
  amount DECIMAL(12,2) NOT NULL,
  status TINYINT NOT NULL COMMENT '0=INIT 2=SUCCESS 3=FAILED',
  channel_trade_no VARCHAR(64) NOT NULL DEFAULT '',
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  UNIQUE KEY uk_pay_no (pay_no),
  UNIQUE KEY uk_pay_channel_trade (channel, channel_trade_no),
  KEY idx_pay_order (order_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS payment_callback_log (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  pay_no VARCHAR(48) NOT NULL,
  payload VARCHAR(4000) NOT NULL,
  process_result TINYINT NOT NULL COMMENT '1=处理 2=重复 3=失败',
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  KEY idx_callback_pay (pay_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS outbox_event (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  event_id VARCHAR(48) NOT NULL,
  aggregate_type VARCHAR(32) NOT NULL,
  aggregate_id VARCHAR(48) NOT NULL,
  event_type VARCHAR(64) NOT NULL,
  payload VARCHAR(4000) NOT NULL,
  status TINYINT NOT NULL DEFAULT 0 COMMENT '0=待发送 1=已发送 2=已消费 3=死信',
  retry_count INT NOT NULL DEFAULT 0,
  next_retry_at DATETIME(3) NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  UNIQUE KEY uk_event_id (event_id),
  KEY idx_outbox_status_retry (status, next_retry_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS idempotent_record (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  biz_type VARCHAR(32) NOT NULL,
  biz_key VARCHAR(128) NOT NULL,
  status TINYINT NOT NULL COMMENT '0=处理中 1=成功 2=失败',
  result_json VARCHAR(4000) NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  UNIQUE KEY uk_idem_type_key (biz_type, biz_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS consumed_event (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  event_id VARCHAR(48) NOT NULL,
  event_type VARCHAR(64) NOT NULL,
  handled_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  UNIQUE KEY uk_consumed_event (event_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='消费端事件去重（T-P2）';

CREATE TABLE IF NOT EXISTS order_notification (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  event_id VARCHAR(48) NOT NULL,
  order_no VARCHAR(40) NOT NULL,
  event_type VARCHAR(64) NOT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  UNIQUE KEY uk_notify_event (event_id),
  KEY idx_notify_order (order_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='消费侧副产物（T-P2 幂等演示）';

CREATE TABLE IF NOT EXISTS recon_diff (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  biz_date DATE NOT NULL,
  diff_type VARCHAR(32) NOT NULL COMMENT 'PAID_ORDER_NO_PAYMENT/PAYMENT_SUCCESS_NOT_PAID/RESERVE_EXPIRED_ACTIVE',
  biz_key VARCHAR(64) NOT NULL,
  detail VARCHAR(500) NOT NULL DEFAULT '',
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  UNIQUE KEY uk_recon_date_type_key (biz_date, diff_type, biz_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='对账差异（T-P2）';