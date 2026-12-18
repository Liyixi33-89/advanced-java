# E08 · MySQL 慢 SQL、索引与深分页

> 状态：**PASS**（本机机制实验，个人能力待评审）。

## 预测（运行前）

20 万行 `e08_order` 无 `user_id` 索引时按 `user_id` 查询走全表扫描；建 `(user_id, created_at)` 索引后 `EXPLAIN` 变为 `ref`；`LIMIT 100000,20` 与 `WHERE id > 100000` 的耗时差距受进程启动开销影响，需以 EXPLAIN 行数为主要证据。

## 断言

sqlLoaded: schema.sql 含 CREATE TABLE/CREATE INDEX/UPDATE ... JOIN, 真实 MySQL 执行：索引前 type=index rows=100020；索引后 type=ref key=idx_user_created rows=40；游标分页 type=range。

## 运行方式

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e02-e12.ps1
```

或单独编译运行：

```powershell
javac -encoding UTF-8 --release 21 -proc:none -d <out> <src>
java -Dstdout.encoding=UTF-8 -cp <out> lab.mysql.MysqlSlowSqlLab
```

统一验证脚本会在外部依赖缺失时把对应实验标为 BLOCKED，不伪造 PASS。

## 边界

- 这是单机/最小实验，不证明生产容量、可用性或个人能力等级。
- 个人掌握需按 [验收标准](../../../01-roadmap/assessment-standard.md) 提交证据并评审。
- 实际观测数据见 [verification.md](verification.md)。
