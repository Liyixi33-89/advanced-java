# E04 · CPU 飙高定位

> 状态：**PASS**（本机机制实验，个人能力待评审）。

## 预测（运行前）

主线程在 `hotHash` 循环中占用 CPU，另 2 个线程休眠；JFR `jdk.ExecutionSample` 的采样应落在 `CpuHotspotLab.main` 的循环行（`hotHash` 被内联），而不是休眠线程。

## 断言

hotspotRan: iterations > 0 且 checksum != 0, JFR 记录 472 次 ExecutionSample，热点样本位于 CpuHotspotLab.main 第 19 行。

## 运行方式

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e02-e12.ps1
```

或单独编译运行：

```powershell
javac -encoding UTF-8 --release 21 -proc:none -d <out> <src>
java -Dstdout.encoding=UTF-8 -cp <out> lab.cpu.CpuHotspotLab
```

统一验证脚本会在外部依赖缺失时把对应实验标为 BLOCKED，不伪造 PASS。

## 边界

- 这是单机/最小实验，不证明生产容量、可用性或个人能力等级。
- 个人掌握需按 [验收标准](../../../01-roadmap/assessment-standard.md) 提交证据并评审。
- 实际观测数据见 [verification.md](verification.md)。
