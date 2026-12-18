# E02～E12 验证报告：E05 · 内存泄漏

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-18 |
| 状态 | PASS（资产；个人待评审） |
| 环境 | Windows 11 / amd64 / 16 CPU；Temurin OpenJDK 21.0.12.1；无第三方 Java 运行依赖（E10 用 Kafka 4.1.2 自带 libs） |
| 命令 | `powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e02-e12.ps1` |
| 入口 | `lab.memory.MemoryLeakLab` |

## 预期

静态 `List<byte[]>` 持续持有 64 × 1MB，堆占用不断上升；`jcmd GC.class_histogram` 中 `[B` 的实例数约 2700、字节数约 50MB；`GC.heap_dump` 生成约 70MB 的 hprof。

## 原始输出

stdout:

```text
E05 retainedMB=16
E05 retainedMB=32
E05 retainedMB=48
E05 retainedMB=64
ASSERT retainedChunks OK chunks=64 usedMB=71
RESULT PASS E05
```

stderr: 空。

附加观测：`jcmd <pid> GC.class_histogram` 中 `[B` 2729 个实例共 50487456 字节；`GC.heap_dump` 生成 70296879 字节的 `e05.hprof`（仅本地，不入库）。

## 局限

heap dump 与 hprof 文件较大，仅保留在本地 `.build` 不入库，不在仓库内用 MAT 做图形化支配树分析（本机未装 MAT）；引用链结论来自代码结构（静态 `LEAK` 根引用），需要在 MAT 中复核后才能称为“已用 MAT 定位”。
