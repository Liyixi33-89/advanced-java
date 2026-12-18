# E02～E12 验证报告：E02 · JMM 与可见性

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-18 |
| 状态 | PASS（资产；个人待评审） |
| 环境 | Windows 11 / amd64 / 16 CPU；Temurin OpenJDK 21.0.12.1；无第三方 Java 运行依赖（E10 用 Kafka 4.1.2 自带 libs） |
| 命令 | `powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e02-e12.ps1` |
| 入口 | `lab.jmm.JmmLab` |

## 预期

两个线程都先读到 0 再各自写 1 → 最终为 1（丢失一次更新）；volatile 写的停止标志能被另一线程看到并退出；8 线程各 20000 次普通 `++` 会丢更新，`AtomicInteger` 精确等于 160000。

## 原始输出

stdout:

```text
ASSERT raceCheckThenAct OK final=1 expected=1 (lost update)
ASSERT volatileStopFlag OK workerStopped=true
ASSERT atomicCounter OK unsafe=64558 atomic=160000 expected=160000
RESULT PASS E02
```

stderr: 空。

## 局限

只确定性复现“读改写丢失”，未声称复现“非 volatile 永不退出”的 JIT 可见性故障；不同硬件/编译器下 unsafe 丢更新量会变。
