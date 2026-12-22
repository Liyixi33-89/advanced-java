# 项目三 C-P0 · 数据库设计草案

> 状态：**draft**（未建库、未运行迁移）。MySQL 8.0 为候选基线。

## 1. 表清单

| 表 | 用途 |
|---|---|
| `app` | 应用维度（tenant/env/app_name/namespace） |
| `config_item` | 当前生效配置项（value_type、md5、version） |
| `config_version` | 版本元数据（状态：DRAFT/PUBLISHED/ROLLED_BACK） |
| `config_snapshot` | 版本快照（不可变） |
| `release_record` | 灰度/分批发布记录 |
| `client_instance` | 客户端实例上报（current_version、md5_snapshot） |
| `audit_log` | 操作审计（只追加） |

## 2. 关键 DDL（草案，未执行）

```sql
CREATE TABLE app (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  tenant VARCHAR(64) NOT NULL DEFAULT 'default',
  env VARCHAR(16) NOT NULL,
  app_name VARCHAR(64) NOT NULL,
  namespace VARCHAR(64) NOT NULL DEFAULT 'public',
  owner VARCHAR(64) NOT NULL DEFAULT '',
  UNIQUE KEY uk_app (tenant, env, app_name, namespace)
) ENGINE=InnoDB;

CREATE TABLE config_item (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  app_id BIGINT NOT NULL,
  config_key VARCHAR(255) NOT NULL,
  config_value TEXT NOT NULL,
  value_type VARCHAR(16) NOT NULL DEFAULT 'STRING',
  md5 CHAR(32) NOT NULL,
  version BIGINT NOT NULL DEFAULT 0,
  updated_by VARCHAR(64) NOT NULL DEFAULT '',
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  UNIQUE KEY uk_app_key (app_id, config_key),
  KEY idx_app (app_id)
) ENGINE=InnoDB;

CREATE TABLE config_version (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  app_id BIGINT NOT NULL,
  version BIGINT NOT NULL,
  status VARCHAR(16) NOT NULL COMMENT 'DRAFT/PUBLISHED/ROLLED_BACK',
  release_mode VARCHAR(16) NOT NULL DEFAULT 'FULL',
  operator VARCHAR(64) NOT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  published_at DATETIME(3) NULL,
  UNIQUE KEY uk_app_version (app_id, version)
) ENGINE=InnoDB;

CREATE TABLE config_snapshot (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  version_id BIGINT NOT NULL,
  config_key VARCHAR(255) NOT NULL,
  config_value TEXT NOT NULL,
  md5 CHAR(32) NOT NULL,
  UNIQUE KEY uk_version_key (version_id, config_key)
) ENGINE=InnoDB;

CREATE TABLE release_record (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  app_id BIGINT NOT NULL,
  version_id BIGINT NOT NULL,
  batch_no INT NOT NULL DEFAULT 1,
  target_type VARCHAR(16) NOT NULL COMMENT 'IP/TAG/RATIO/ALL',
  target_value VARCHAR(500) NOT NULL DEFAULT '',
  status VARCHAR(16) NOT NULL COMMENT 'PENDING/RELEASING/SUCCESS/FAILED/AUTO_ROLLBACK',
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
) ENGINE=InnoDB;

CREATE TABLE client_instance (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  app_id BIGINT NOT NULL,
  client_id VARCHAR(128) NOT NULL,
  ip VARCHAR(64) NOT NULL,
  labels JSON NULL,
  current_version BIGINT NOT NULL DEFAULT 0,
  last_poll_at DATETIME(3) NOT NULL,
  status TINYINT NOT NULL DEFAULT 1,
  UNIQUE KEY uk_app_client (app_id, client_id),
  KEY idx_app_status (app_id, status)
) ENGINE=InnoDB;

CREATE TABLE audit_log (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  tenant VARCHAR(64) NOT NULL DEFAULT 'default',
  env VARCHAR(16) NOT NULL,
  app_name VARCHAR(64) NOT NULL,
  action VARCHAR(32) NOT NULL,
  target VARCHAR(255) NOT NULL,
  before_val TEXT NULL,
  after_val TEXT NULL,
  operator VARCHAR(64) NOT NULL,
  trace_id VARCHAR(64) NOT NULL DEFAULT '',
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  KEY idx_app_created (app_name, created_at)
) ENGINE=InnoDB;
```

## 3. 约束与原则

- 环境隔离由 `app_id` 维度保证：dev 的配置查询不到 prod 的 app_id。
- `config_snapshot` 不可变（只 INSERT）；回滚以旧快照创建新版本。
- `client_instance.current_version` 用于灰度生效验证（计划）。
- 审计只追加，记录 before/after。

## 4. 关联

[ARCH.md](ARCH.md)、[14-cross-domain/observability](../../14-cross-domain/observability-system.md)、[14-cross-domain/api-contract](../../14-cross-domain/api-contract-governance.md)。
