CREATE TABLE IF NOT EXISTS job (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  job_key VARCHAR(64) NOT NULL,
  name VARCHAR(128) NOT NULL,
  handler_type VARCHAR(32) NOT NULL,
  handler_param JSON NOT NULL,
  schedule_type VARCHAR(16) NOT NULL COMMENT 'CRON/FIXED_RATE/ONCE',
  cron_expr VARCHAR(64) NOT NULL DEFAULT '',
  shard_total INT NOT NULL DEFAULT 1,
  timeout_sec INT NOT NULL DEFAULT 300,
  retry_max INT NOT NULL DEFAULT 3,
  status TINYINT NOT NULL DEFAULT 1 COMMENT '1启用 0暂停 2下线',
  next_fire_time DATETIME(3) NULL,
  version INT NOT NULL DEFAULT 0,
  UNIQUE KEY uk_job_key (job_key),
  KEY idx_status_next_fire (status, next_fire_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS job_execution (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  exec_id VARCHAR(48) NOT NULL,
  job_id BIGINT NOT NULL,
  job_key VARCHAR(64) NOT NULL,
  shard_index INT NOT NULL DEFAULT 0,
  planned_fire_time DATETIME(3) NOT NULL,
  worker_id VARCHAR(64) NOT NULL DEFAULT '',
  attempt INT NOT NULL DEFAULT 0 COMMENT '执行尝试序号（每次 claim 递增，0 表示未领取）',
  status TINYINT NOT NULL COMMENT '0等待 1执行中 2成功 3失败 4超时 5取消',
  retry_count INT NOT NULL DEFAULT 0,
  cancel_requested TINYINT NOT NULL DEFAULT 0,
  start_time DATETIME(3) NULL,
  end_time DATETIME(3) NULL,
  error_msg VARCHAR(2000) NOT NULL DEFAULT '',
  UNIQUE KEY uk_exec_id (exec_id),
  UNIQUE KEY uk_job_plan_shard (job_id, planned_fire_time, shard_index),
  KEY idx_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS worker (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  worker_id VARCHAR(64) NOT NULL,
  address VARCHAR(128) NOT NULL,
  status TINYINT NOT NULL COMMENT '1在线 0离线',
  last_heartbeat DATETIME(3) NOT NULL,
  capacity INT NOT NULL DEFAULT 16,
  running_count INT NOT NULL DEFAULT 0,
  UNIQUE KEY uk_worker_id (worker_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS shard_assignment (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  job_id BIGINT NOT NULL,
  shard_index INT NOT NULL,
  worker_id VARCHAR(64) NOT NULL,
  assign_version BIGINT NOT NULL,
  assigned_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  UNIQUE KEY uk_job_shard (job_id, shard_index),
  KEY idx_worker (worker_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS scheduler_node (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  node_id VARCHAR(64) NOT NULL,
  role TINYINT NOT NULL COMMENT '1 LEADER 2 FOLLOWER',
  fence_token BIGINT NOT NULL DEFAULT 0,
  last_active DATETIME(3) NOT NULL,
  UNIQUE KEY uk_node_id (node_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS fence_state (
  name VARCHAR(64) PRIMARY KEY,
  token BIGINT NOT NULL,
  updated_by VARCHAR(64) NOT NULL DEFAULT '',
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS retry_queue (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  exec_id VARCHAR(48) NOT NULL,
  retry_at DATETIME(3) NOT NULL,
  retry_count INT NOT NULL,
  reason VARCHAR(500) NOT NULL DEFAULT '',
  status TINYINT NOT NULL DEFAULT 0 COMMENT '0待重试 1已领取 2已完成',
  UNIQUE KEY uk_exec_retry (exec_id, retry_count),
  KEY idx_status_retry (status, retry_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
