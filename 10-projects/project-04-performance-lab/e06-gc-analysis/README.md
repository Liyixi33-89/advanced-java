# E06 · GC 日志与停顿

> 状态：**PASS**（本机机制实验，个人能力待评审）。

## 预测（运行前）

相同 128MB 堆下跑 20 轮短命对象分配：G1 输出大量 Young GC 日志并记录每次 Pause 毫秒数；ZGC 日志条目更少，以并发周期为主。两者断言都应通过。

## 断言

allocationCompleted: sink != 0 且 survivors == 4, G1 日志 53 行，ZGC 日志 25 行，均记录对应 GC 初始化。

## 运行方式

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e02-e12.ps1
```

或单独编译运行：

```powershell
javac -encoding UTF-8 --release 21 -proc:none -d <out> <src>
java -Dstdout.encoding=UTF-8 -cp <out> lab.gc.GcAnalysisLab
```

统一验证脚本会在外部依赖缺失时把对应实验标为 BLOCKED，不伪造 PASS。

## 边界

- 这是单机/最小实验，不证明生产容量、可用性或个人能力等级。
- 个人掌握需按 [验收标准](../../../01-roadmap/assessment-standard.md) 提交证据并评审。
- 实际观测数据见 [verification.md](verification.md)。
