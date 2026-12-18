# E02～E12 验证报告：E03 · 锁竞争

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-18 |
| 状态 | PASS（资产；个人待评审） |
| 环境 | Windows 11 / amd64 / 16 CPU；Temurin OpenJDK 21.0.12.1；无第三方 Java 运行依赖（E10 用 Kafka 4.1.2 自带 libs） |
| 命令 | `powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e02-e12.ps1` |
| 入口 | `lab.lock.LockContentionLab` |

## 预期

4 线程 × 100000 次自增：AtomicLong、synchronized、ReentrantLock 的计数都必须等于 400000；耗时差异在本机微基准中通常很小，不能据此断言哪种方案绝对更快。

## 原始输出

stdout:

```text
ASSERT atomicCount OK count=400000
ASSERT synchronizedCount OK count=400000
ASSERT reentrantLockCount OK count=400000
E03 atomicMs=13.8 syncMs=13.0 lockMs=15.0 threads=4 ops=400000
ASSERT allMethodsPositive OK all counters completed
RESULT PASS E03
```

stderr: 空。

## 局限

4 线程低竞争、无 I/O、无长临界区，JIT 会内化锁；不是高竞争或真实业务的性能结论。未观测到 JDK 21 的“偏向锁/轻量级锁升级”（偏向锁已废弃），不写伪机制结论。
