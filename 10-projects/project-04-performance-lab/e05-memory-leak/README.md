# E05 · 内存泄漏

> 状态：**PASS**（本机机制实验，个人能力待评审）。

## 预测（运行前）

静态 `List<byte[]>` 持续持有 64 × 1MB，堆占用不断上升；`jcmd GC.class_histogram` 中 `[B` 的实例数约 2700、字节数约 50MB；`GC.heap_dump` 生成约 70MB 的 hprof。

## 断言

retainedChunks: LEAK.size() == 64 且 used > 0, class_histogram 中 [B 字节数 50487456，堆转储文件 70296879 字节。

## 运行方式

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e02-e12.ps1
```

或单独编译运行：

```powershell
javac -encoding UTF-8 --release 21 -proc:none -d <out> <src>
java -Dstdout.encoding=UTF-8 -cp <out> lab.memory.MemoryLeakLab
```

统一验证脚本会在外部依赖缺失时把对应实验标为 BLOCKED，不伪造 PASS。

## 边界

- 这是单机/最小实验，不证明生产容量、可用性或个人能力等级。
- 个人掌握需按 [验收标准](../../../01-roadmap/assessment-standard.md) 提交证据并评审。
- 实际观测数据见 [verification.md](verification.md)。
