# E02 · JMM 与可见性

> 状态：**PASS**（本机机制实验，个人能力待评审）。

## 预测（运行前）

两个线程都先读到 0 再各自写 1 → 最终为 1（丢失一次更新）；volatile 写的停止标志能被另一线程看到并退出；8 线程各 20000 次普通 `++` 会丢更新，`AtomicInteger` 精确等于 160000。

## 断言

raceCheckThenAct: final == 1, volatileStopFlag: workerStopped == true, atomicCounter: unsafe < 160000 且 atomic == 160000。

## 运行方式

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e02-e12.ps1
```

或单独编译运行：

```powershell
javac -encoding UTF-8 --release 21 -proc:none -d <out> <src>
java -Dstdout.encoding=UTF-8 -cp <out> lab.jmm.JmmLab
```

统一验证脚本会在外部依赖缺失时把对应实验标为 BLOCKED，不伪造 PASS。

## 边界

- 这是单机/最小实验，不证明生产容量、可用性或个人能力等级。
- 个人掌握需按 [验收标准](../../../01-roadmap/assessment-standard.md) 提交证据并评审。
- 实际观测数据见 [verification.md](verification.md)。
