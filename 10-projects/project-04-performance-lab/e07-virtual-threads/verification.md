# E02～E12 验证报告：E07 · 虚拟线程 vs 平台线程池

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-18 |
| 状态 | PASS（资产；个人待评审） |
| 环境 | Windows 11 / amd64 / 16 CPU；Temurin OpenJDK 21.0.12.1；无第三方 Java 运行依赖（E10 用 Kafka 4.1.2 自带 libs） |
| 命令 | `powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e02-e12.ps1` |
| 入口 | `lab.virtualthread.VirtualThreadLab` |

## 预期

1000 个各 sleep 200ms 的任务：虚拟线程几乎同时完成（约 200ms 量级）；100 个固定平台线程需分 10 批，约 2s。

## 原始输出

stdout:

```text
E07 virtualMs=252 platformMs=2053 tasks=1000 platformThreads=100 sleepMs=200
ASSERT virtualFasterForBlocking OK virtual=252ms platform=2053ms
RESULT PASS E07
```

stderr: 空。

## 局限

纯 sleep 阻塞，无 CPU 计算；虚拟线程不提升 CPU 密集吞吐，仍受载体线程与下游资源限制。未做线程数上限与内存占用对比。
