---
topic-id: jdbc-hikaricp
stage: L-P1
status: experimentally-verified
target-level: L4
evidence: theory + source-verified + experiment
env: HikariCP 5.0.1 / mysql-connector-j 8.3.0 / MySQL 8.0.45 / Temurin OpenJDK 21.0.12.1
prerequisites:

  - ../../01-roadmap/phase-plan.md
  - ../spring-ioc/spring-ioc-container.md
updated: 2026-12-24
---

# JDBC 与 HikariCP 连接池

## 学习目标

能解释 JDBC 的执行链路（`Connection` → `Statement`/`PreparedStatement` → `ResultSet`）、HikariCP 的池化模型与关键参数（`maximumPoolSize`、`connectionTimeout`、`minimumIdle`、`leakDetectionThreshold`），并能定位「连接池耗尽 / 借连接超时 / 慢 SQL 占用连接」类故障。

## 前置检查

1. `Statement` 与 `PreparedStatement` 的差异？为什么后者能防 SQL 注入？
2. HikariCP `connectionTimeout` 与数据库 `socketTimeout`、`innodb_lock_wait_timeout` 分别是什么超时？
3. `maximumPoolSize` 设多大合适？为什么不是越大越好？
4. 连接泄漏（借出不还）会表现为什么症状？怎么定位？
5. `minimumIdle=0` 与 `minimumIdle=maximumPoolSize` 的行为差异？

## 原理与架构

- **JDBC 执行链路**：`DriverManager.getConnection`（或 `DataSource.getConnection`）→ `Connection.createStatement`/`prepareStatement` → `execute`/`executeQuery` → `ResultSet` 逐行读取 → `close` 释放。`PreparedStatement` 预编译并参数绑定，避免拼接注入。
- **连接池模型**：HikariCP 维护 `ConcurrentBag` 连接池，`getConnection` 从池中借出（`borrow`）、`close` 归还（`recycle`）；池满且无空闲时新请求排队等待，超过 `connectionTimeout` 抛 `SQLTransientConnectionException`。
- **关键参数**：`maximumPoolSize`（最大连接数，默认 10）、`minimumIdle`（最小空闲，默认等于 maximumPoolSize）、`connectionTimeout`（借连接超时，默认 30s）、`idleTimeout`、`maxLifetime`（连接最大存活，需小于数据库 `wait_timeout`）、`validationTimeout`、`leakDetectionThreshold`（借出超过阈值记录泄漏栈）。
- **池大小估算**：`connections = ((core_count * 2) + effective_spindle_count)`（PostgreSQL wiki 经验公式）；实际需结合 DB 连接上限、查询耗时与并发。
- **连接与事务**：Spring `DataSourceTransactionManager` 把连接绑定到线程（`TransactionSynchronizationManager`），事务内多次 `JdbcTemplate` 复用同一连接；事务不结束连接不归还。
- **故障模式**：池耗尽（泄漏/慢查询/长事务）、借连接超时、连接被数据库关闭（`wait_timeout` 小于 `maxLifetime`）、连接池与 DB `max_connections` 不匹配（多实例 × 池大小 > max_connections）。

```mermaid
flowchart LR
  A[getConnection] --> B{池中有空闲?}
  B -->|是| C[借出连接]
  B -->|否且未达 maximumPoolSize| D[新建连接]
  B -->|否且已满| E[排队等待 connectionTimeout]
  E -->|超时| F[SQLTransientConnectionException]
  C --> G[执行 SQL]
  G --> H[close 归还]
```

## 源码定位

| 版本 | 类 / 方法 | 源码路径 | 核对状态 |
|---|---|---|---|
| HikariCP 5.0.1 | `HikariPool#getConnection`、`HikariDataSource#getConnection` | `com.zaxxer.hikari.pool.HikariPool` | 资料索引（行为由 E19 验证） |
| HikariCP 5.0.1 | `HikariConfig` 参数默认值 | `com.zaxxer.hikari.HikariConfig` | 资料索引 |
| mysql-connector-j 8.3.0 | `ConnectionImpl` | `com.mysql.cj.jdbc.ConnectionImpl` | 资料索引 |

## 最小实现

- 代码位置：[E19 实验](../../10-projects/project-04-performance-lab/e19-hikari-pool/src/main/java/lab/pool/HikariPoolLab.java)（HikariCP 5.0.1 + 真实 MySQL 8.0.45）。
- 实验断言（5 项全部 PASS，见 [verification](../../10-projects/project-04-performance-lab/e19-hikari-pool/verification.md)）：
  - `exhaustTimeout`：`maximumPoolSize=2`，借出 2 个后第 3 个 800ms 超时（实测 817ms）抛 `SQLTransientConnectionException`；
  - `recoverAfterReturn`：归还一个后第 3 个成功；
  - `leakExhausts`：借出 2 个不归还 → 并发请求全部超时（2/2 失败）；
  - `leakRecovery`：池满时第 3 个超时，归还后恢复；
  - `mxBeanCounts`：`HikariPoolMXBean` 借出后 `active>=1`，归还后下降（`minimumIdle=0` 时借出前 `total=0`）。

## 业务场景

- 适用：所有通过 JDBC/连接池访问关系型数据库的 Java 服务。
- 不适用：无状态计算服务；或使用 reactive/非阻塞驱动（R2DBC）的场景，连接池模型不同。
- 规模假设：示例；多实例部署时 `实例数 × maximumPoolSize` 必须小于数据库 `max_connections`。

## 故障与边界

| 异常 | 触发条件 | 系统表现 | 恢复/规避 |
|---|---|---|---|
| 借连接超时 | 池满且等待超过 `connectionTimeout` | `SQLTransientConnectionException` | 查泄漏、缩小事务、调大池或加快 SQL |
| 连接泄漏 | 借出不还（忘记 close） | 池逐渐耗尽 | `leakDetectionThreshold` 记录栈、try-with-resources |
| 长事务占连接 | 事务内慢查询/RPC | 池耗尽、锁等待 | 缩小事务范围（E16/E17/E19） |
| `wait_timeout` 关闭连接 | `maxLifetime` 大于 DB `wait_timeout` | 偶发连接关闭异常 | `maxLifetime` 小于 DB `wait_timeout` |
| `Too many connections` | 多实例总连接数超过 DB 上限 | 建连失败 | 降低池大小/实例数、核对 `max_connections` |
| 池预热抖动 | `minimumIdle=0` 冷启动按需建连 | 启动后首波请求慢 | 设置合理 `minimumIdle` |

## 性能

- 关注指标：借连接等待时间、`activeConnections`、`idleConnections`、`threadsAwaitingConnection`、慢 SQL 耗时。
- 实测数据：E19 实测第 3 个连接 817ms 超时；E16 交易项目曾遇到 `maximum-pool-size: 32` + 多 Spring 上下文导致 `Too many connections`（已改 8）。
- 成本与容量边界：连接建立（TCP + 认证）成本高，需池化；但池越大对 DB 并发压力越大。

## 方案权衡

| 方案 | 收益 | 代价/复杂度 | 运维与成本 | 适用边界 |
|---|---|---|---|---|
| HikariCP（本文） | 高性能、默认选择 | 参数需调 | 低 | Spring Boot 默认 |
| Tomcat JDBC Pool | 功能多 | 略重 | 中 | 需要特定功能 |
| Apache DBCP2 | 老牌 | 较慢 | 中 | 遗留系统 |
| 无池（每次建连） | 简单 | 性能极差 | 低 | 脚本/低频工具 |

## 项目映射

- [E19 HikariCP 连接池耗尽与恢复](../../10-projects/project-04-performance-lab/e19-hikari-pool/verification.md)：唯一实验载体。
- 交易/调度/配置三个项目均使用 HikariCP；`application.yml` 中 `hikari.maximum-pool-size`、`connection-timeout` 为实际配置。

## 验收

- 机器：`tools/verify-e19-hikari.ps1`（5 条断言 PASS，exit 0）。
- 个人：能解释借连接超时与锁等待超时的区别、能定位泄漏、能给出池大小估算。
- 判定人：学习者 + 评审。

## 演进与复盘

- 规模增长后的瓶颈：池耗尽、DB 连接上限。
- 迁移与回退路径：调整池大小、切换连接池实现。
- 技术债与下一步：补充 `leakDetectionThreshold` 与 Micrometer 连接池指标采集实验。
