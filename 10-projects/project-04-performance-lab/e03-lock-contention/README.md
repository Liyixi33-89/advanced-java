# E03 · 锁竞争

> 状态：**PASS**（本机机制实验，个人能力待评审）。

## 预测（运行前）

4 线程 × 100000 次自增：AtomicLong、synchronized、ReentrantLock 的计数都必须等于 400000；耗时差异在本机微基准中通常很小，不能据此断言哪种方案绝对更快。

## 断言

atomicCount == 400000, synchronizedCount == 400000, reentrantLockCount == 400000, 三种方法耗时均 > 0。

## 运行方式

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e02-e12.ps1
```

或单独编译运行：

```powershell
javac -encoding UTF-8 --release 21 -proc:none -d <out> <src>
java -Dstdout.encoding=UTF-8 -cp <out> lab.lock.LockContentionLab
```

统一验证脚本会在外部依赖缺失时把对应实验标为 BLOCKED，不伪造 PASS。

## 边界

- 这是单机/最小实验，不证明生产容量、可用性或个人能力等级。
- 个人掌握需按 [验收标准](../../../01-roadmap/assessment-standard.md) 提交证据并评审。
- 实际观测数据见 [verification.md](verification.md)。
