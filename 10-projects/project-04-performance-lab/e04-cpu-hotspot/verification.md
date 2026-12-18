# E02～E12 验证报告：E04 · CPU 飙高定位

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-18 |
| 状态 | PASS（资产；个人待评审） |
| 环境 | Windows 11 / amd64 / 16 CPU；Temurin OpenJDK 21.0.12.1；无第三方 Java 运行依赖（E10 用 Kafka 4.1.2 自带 libs） |
| 命令 | `powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e02-e12.ps1` |
| 入口 | `lab.cpu.CpuHotspotLab` |

## 预期

主线程在 `hotHash` 循环中占用 CPU，另 2 个线程休眠；JFR `jdk.ExecutionSample` 的采样应落在 `CpuHotspotLab.main` 的循环行（`hotHash` 被内联），而不是休眠线程。

## 原始输出

stdout:

```text
E04 iterations=67618878 checksum=-2941853440418062354
ASSERT hotspotRan OK iterations=67618878 checksum=-2941853440418062354
RESULT PASS E04
```

stderr: 空。

附加观测：JFR 文件 `.build-e02-e12/logs/e04.jfr`（253077 字节），`jfr summary` 显示 `jdk.ExecutionSample` 472 次；`jfr print --events jdk.ExecutionSample` 样本落在 `CpuHotspotLab.main` 第 19 行。

## 局限

JFR 采样有开销，样本数为单次 15s 运行结果；未使用 async-profiler（本机未安装），未生成火焰图文件；热点方法被 JIT 内联，火焰图会显示调用者行号。
