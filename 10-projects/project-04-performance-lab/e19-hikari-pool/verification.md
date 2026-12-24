# 验证报告：E19 · HikariCP 连接池耗尽与恢复

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-24 |
| 状态 | PASS（资产；个人待评审） |
| 环境 | Windows 11 / amd64；Temurin OpenJDK 21；MySQL 8.0.45（临时实例 13306）；HikariCP 5.0.1；mysql-connector-j 8.3.0 |
| 命令 | `powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e19-hikari.ps1` |
| 入口 | `lab.pool.HikariPoolLab` |

## 断言结果（原始输出摘录）

```text
ASSERT exhaustTimeout OK code=SQLTransientConnectionException:e19-pool - Connection is not available elapsedMs=817
ASSERT recoverAfterReturn OK c3=true
ASSERT leakExhausts OK failedRequests=2
ASSERT leakRecovery OK thirdFailed=true
ASSERT mxBeanCounts OK total=1 active=1 idle=0 activeAfterClose=0
RESULT PASS E19
E19 exit=0
```

## 结论

- 池满（max=2）时第 3 个连接在 800ms 连接超时后抛 `SQLTransientConnectionException`（实测 817ms）；
- 归还一个连接后第 3 个请求成功——池可恢复；
- 两个连接被借出不还时，并发请求全部超时（2/2 失败），复现连接池耗尽；
- MXBean：借出后 active≥1，归还后 active 下降；`minimumIdle=0` 时 total 可为 0（按需创建）。

## 过程中修复的问题

1. 初版 `mxBeanCounts` 在借出前读 `total` 期望 ≥1 —— `minimumIdle=0` 时池不预先创建连接，改为借出后读取；
2. 初版 `leakRecovery` 断言写反（期望第 3 个不超时）——池满时第 3 个本应超时，修正为 `thirdFailed` 为真、归还后恢复。

## 局限

未覆盖慢 SQL 占用、`leakDetectionThreshold` 告警、Micrometer 指标采集。
