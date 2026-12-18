# E02～E12 验证报告：E06 · GC 日志与停顿

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-18 |
| 状态 | PASS（资产；个人待评审） |
| 环境 | Windows 11 / amd64 / 16 CPU；Temurin OpenJDK 21.0.12.1；无第三方 Java 运行依赖（E10 用 Kafka 4.1.2 自带 libs） |
| 命令 | `powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e02-e12.ps1` |
| 入口 | `lab.gc.GcAnalysisLab` |

## 预期

相同 128MB 堆下跑 20 轮短命对象分配：G1 输出大量 Young GC 日志并记录每次 Pause 毫秒数；ZGC 日志条目更少，以并发周期为主。两者断言都应通过。

## 原始输出

stdout:

```text
E06 rounds=20 sink=-189760 survivors=4
ASSERT allocationCompleted OK survivors=4
RESULT PASS E06
```

stderr: 空。

附加观测：G1 `e06-g1.log` 53 行（如 `Pause Young ... 2.071ms`、`1.576ms`），ZGC `e06-zgc.log` 25 行；JVM 参数 `-Xms128m -Xmx128m`。

## 局限

分配压力远低于生产；只是日志/模式对比，不能推导 GC 吞吐优劣或停顿 SLA。未测 Full GC 场景。
