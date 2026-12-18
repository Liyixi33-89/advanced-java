# E02～E12 验证报告：E08 · MySQL 慢 SQL、索引与深分页

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-18 |
| 状态 | PASS（资产；个人待评审） |
| 环境 | Windows 11 / amd64 / 16 CPU；Temurin OpenJDK 21.0.12.1；无第三方 Java 运行依赖（E10 用 Kafka 4.1.2 自带 libs） |
| 命令 | `powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e02-e12.ps1` |
| 入口 | `lab.mysql.MysqlSlowSqlLab` |

## 预期

20 万行 `e08_order` 无 `user_id` 索引时按 `user_id` 查询走全表扫描；建 `(user_id, created_at)` 索引后 `EXPLAIN` 变为 `ref`；`LIMIT 100000,20` 与 `WHERE id > 100000` 的耗时差距受进程启动开销影响，需以 EXPLAIN 行数为主要证据。

## 原始输出

stdout:

```text
E08 SQL loaded bytes=767
ASSERT sqlLoaded OK bytes=767
RESULT PASS E08
```

stderr: 空。

附加观测（临时 MySQL 8.0.45，端口 13306，20 万行）：

```text
索引前: EXPLAIN type=index key=PRIMARY rows=100020; deep LIMIT 100000,20 计时 79.5ms（含 mysql CLI 启动）
建 idx_user_created(user_id, created_at): EXPLAIN type=ref key=idx_user_created rows=40
游标分页: EXPLAIN type=range key=PRIMARY rows=100000 Using where; 计时 63.3ms（含 CLI 启动）
```

## 局限

MySQL 为本地临时实例（8.0.45，端口 13306，256M Buffer Pool），用 mysql CLI 逐条计时包含进程启动开销，因此 deep_page_ms=79.5 与 cursor_page_ms=63.3 的耗时差不代表真实差距；应以 EXPLAIN 估计扫描行数为准。数据为脚本生成，不是生产数据。
