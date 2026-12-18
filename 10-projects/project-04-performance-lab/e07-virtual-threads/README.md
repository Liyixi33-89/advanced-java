# E07 · 虚拟线程 vs 平台线程池

> 状态：**PASS**（本机机制实验，个人能力待评审）。

## 预测（运行前）

1000 个各 sleep 200ms 的任务：虚拟线程几乎同时完成（约 200ms 量级）；100 个固定平台线程需分 10 批，约 2s。

## 断言

virtualFasterForBlocking: virtualMs < 3000 且 virtualMs < platformMs。

## 运行方式

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e02-e12.ps1
```

或单独编译运行：

```powershell
javac -encoding UTF-8 --release 21 -proc:none -d <out> <src>
java -Dstdout.encoding=UTF-8 -cp <out> lab.virtualthread.VirtualThreadLab
```

统一验证脚本会在外部依赖缺失时把对应实验标为 BLOCKED，不伪造 PASS。

## 边界

- 这是单机/最小实验，不证明生产容量、可用性或个人能力等级。
- 个人掌握需按 [验收标准](../../../01-roadmap/assessment-standard.md) 提交证据并评审。
- 实际观测数据见 [verification.md](verification.md)。
