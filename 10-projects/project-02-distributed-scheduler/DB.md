# 项目二 S-P0 · 数据库设计草案

> 状态：**draft**（未建库、未运行迁移）。MySQL 8.0 为候选基线。

## 1. 表清单

| 表 | 用途 |
|---|---|
| `job` | 任务定义（job_key、Cron/频率、handler、分片数、超时、重试） |
| `job_execution` | 执行记录（exec_id、job_id、分片、状态、worker、时间、错误） |
| `job_execution_log` | 执行日志 |
| `worker` | Worker 实例（worker_id、地址、状态、心跳、容量） |
| `shard_assignment` | 分片分配（job_id、shard_index、worker_id、assign_version） |
| `scheduler_node` | 调度节点（role、fence_token、last_active） |
| `retry_queue` | 重试队列（exec_id、retry_at、retry_count、状态） |

## 2. 关键 DDL（草案，未执行）

```sql
CREATE TABLE job (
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
) ENGINE=InnoDB;

CREATE TABLE job_execution (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  exec_id VARCHAR(48) NOT NULL,
  job_id BIGINT NOT NULL,
  job_key VARCHAR(64) NOT NULL,
  shard_index INT NOT NULL DEFAULT 0,
  planned_fire_time DATETIME(3) NOT NULL,
  worker_id VARCHAR(64) NOT NULL DEFAULT '',
  status TINYINT NOT NULL COMMENT '0等待 1执行中 2成功 3失败 4超时 5取消',
  retry_count INT NOT NULL DEFAULT 0,
  start_time DATETIME(3) NULL,
  end_time DATETIME(3) NULL,
  error_msg VARCHAR(2000) NOT NULL DEFAULT '',
  UNIQUE KEY uk_exec_id (exec_id),
  UNIQUE KEY uk_job_plan_shard (job_id, planned_fire_time, shard_index),
  KEY idx_status (status)
) ENGINE=InnoDB;

CREATE TABLE worker (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  worker_id VARCHAR(64) NOT NULL,
  address VARCHAR(128) NOT NULL,
  status TINYINT NOT NULL COMMENT '1在线 0离线',
  last_heartbeat DATETIME(3) NOT NULL,
  capacity INT NOT NULL DEFAULT 16,
  running_count INT NOT NULL DEFAULT 0,
  UNIQUE KEY uk_worker_id (worker_id)
) ENGINE=InnoDB;

CREATE TABLE shard_assignment (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  job_id BIGINT NOT NULL,
  shard_index INT NOT NULL,
  worker_id VARCHAR(64) NOT NULL,
  assign_version BIGINT NOT NULL,
  assigned_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  UNIQUE KEY uk_job_shard (job_id, shard_index),
  KEY idx_worker (worker_id)
) ENGINE=InnoDB;

CREATE TABLE scheduler_node (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  node_id VARCHAR(64) NOT NULL,
  role TINYINT NOT NULL COMMENT '1 LEADER 2 FOLLOWER',
  fence_token BIGINT NOT NULL DEFAULT 0,
  last_active DATETIME(3) NOT NULL,
  UNIQUE KEY uk_node_id (node_id)
) ENGINE=InnoDB;

CREATE TABLE retry_queue (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  exec_id VARCHAR(48) NOT NULL,
  retry_at DATETIME(3) NOT NULL,
  retry_count INT NOT NULL,
  reason VARCHAR(500) NOT NULL DEFAULT '',
  status TINYINT NOT NULL DEFAULT 0 COMMENT '0待重试 1已领取 2已完成',
  UNIQUE KEY uk_exec_retry (exec_id, retry_count),
  KEY idx_status_retry (status, retry_at)
) ENGINE=InnoDB;
```

## 3. 约束与原则

- `uk_job_plan_shard` 是防重复执行的数据库最终防线（同一任务同一计划时间同一分片只能一条记录）。
- `assign_version` 单调递增，旧分配延迟到达时被条件更新拒绝（Fencing）。
- 执行记录按 `planned_fire_time` 日期归档/分表（超大量时）。

## 4. 关联

[ARCH.md](ARCH.md)、[04/distributed-coordination](../../04-distributed-system/distributed-coordination/leader-election-lease.md)、[04/distributed-lock](../../04-distributed-system/distributed-lock/distributed-lock-fencing.md)。
