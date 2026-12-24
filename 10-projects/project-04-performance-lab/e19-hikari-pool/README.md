# E19 · HikariCP 连接池耗尽与恢复

> 状态：**PASS**（真实 MySQL 8.0.45 + HikariCP 5.0.1；个人能力待评审）。

## 目标

| 断言 | 行为 |
|---|---|
| `exhaustTimeout` | `maximumPoolSize=2`：借出 2 个后第 3 个在 `connectionTimeout`（800ms）超时 → `SQLTransientConnectionException` |
| `recoverAfterReturn` | 归还一个连接后，第 3 个请求成功借到 |
| `leakExhausts` | 借出 2 个连接都不归还（模拟泄漏）→ 并发请求全部超时（2/2 失败） |
| `leakRecovery` | 池满时第 3 个确实超时；归还泄漏连接后池恢复可用 |
| `mxBeanCounts` | `HikariPoolMXBean`：借出后 `active>=1`，归还后 `active` 下降 |

## 运行

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e19-hikari.ps1
```

依赖临时 MySQL（13306）与 `~/.m2` 中的 HikariCP 5.0.1、mysql-connector-j 8.3.0；未就绪时 `BLOCKED` 退出 2。

## 结论

- HikariCP 的 `connectionTimeout` 是**借连接超时**（默认 30s），池满时请求排队到超时失败（`SQLTransientConnectionException`），不是 SQL 超时；
- 连接泄漏（借出不还）会耗尽 `maximumPoolSize`，现象是大量请求在借连接处超时；`leakDetectionThreshold` 用于告警慢泄漏；
- 归还连接后池立即可用——所以「泄漏」才是真正耗尽的原因，单纯并发高峰会在排队后恢复；
- `minimumIdle=0` 时连接按需创建（`total` 可为 0），生产建议 `minimumIdle` 与 `maximumPoolSize` 接近以减少建连抖动。

## 边界

- 未测慢 SQL 长时间占用导致池耗尽（结合 `maximumPoolSize` 与 SQL 超时）；
- 未测 `leakDetectionThreshold` 告警与连接池指标（Micrometer）采集。

实际输出见 [verification.md](verification.md)。
