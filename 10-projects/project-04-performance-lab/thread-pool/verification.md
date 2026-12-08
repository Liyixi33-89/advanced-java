# 实验报告：ThreadPoolExecutor 试点

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-08 |
| 状态 | **PASS**（资产通过；个人能力待评审） |
| 环境 | Windows 11；Temurin OpenJDK 21.0.12.1；无第三方 Java 依赖 |
| 代码 | `src/main/java/lab/threadpool/ThreadPoolLab.java`，JDK 原生编译 |
| 判定 | E1～E5 退出码 0；NEG 退出码非 0 |

## 执行命令

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-thread-pool.ps1
```

脚本先 `javac -encoding UTF-8 -d .build/classes <source>`，再逐个运行 `java -cp .build/classes lab.threadpool.ThreadPoolLab <exp>`。

## 预期断言

| 实验 | 预期 | 实际 | 结果 |
|---|---|---|---|
| E1 | `poolSize=2, queue=1, started=1, rejected=0` | 一致 | PASS |
| E2（前 4 个） | `(poolSize=2, queue=2)`, `started=3` | 一致 | PASS |
| E2（第 5 个） | `(poolSize=3, queue=2)`, `started=2` | 一致 | PASS |
| E3 | `rejected=1, poolSize=2, queue=1` | 一致 | PASS |
| E4 | `peak=2 → after=1` | 一致 | PASS |
| E5 | `observed=IllegalStateException, completedTasks=2, poolSize=1` | 一致 | PASS |
| NEG | 故意断言失败，退出码非 0 | 退出码 1 | PASS（负样本生效） |

## 实际输出（最终运行，中文已按 UTF-8 整理）

```text
JDK: openjdk version "21.0.12.1" 2026-08-18 LTS
compiling: .../ThreadPoolLab.java
--- E1 ---
== E1 core 线程按需创建 ==
E1 observed poolSize=2 queue=1 started=1 rejected=0
ASSERT E1 OK expect poolSize=2 queue=1 rejected=0
RESULT PASS E1
--- E2 ---
== E2 队列优先于扩容 ==
E2 after4 poolSize=2 queue=2
E2 after5 poolSize=3 queue=2
ASSERT E2 OK expect after4(2,2) after5(3,2)
RESULT PASS E2
--- E3 ---
== E3 拒绝策略触发 ==
REJECTED task=lab.threadpool.ThreadPoolLab$$Lambda/...
E3 rejected=1 poolSize=2 queue=1
ASSERT E3 OK expect rejected=1 poolSize=2 queue=1
RESULT PASS E3
--- E4 ---
== E4 非 core 线程回收 ==
E4 peak=2 after=1
ASSERT E4 OK expect peak=2 after=1
RESULT PASS E4
--- E5 ---
== E5 任务异常与线程替换 ==
Exception in thread "e5-1" java.lang.IllegalStateException: lab-exception
    at lab.threadpool.ThreadPoolLab.lambda$experiment5$7(ThreadPoolLab.java:173)
    at java.base/java.util.concurrent.ThreadPoolExecutor.runWorker(ThreadPoolExecutor.java:1144)
    at java.base/java.util.concurrent.ThreadPoolExecutor$Worker.run(ThreadPoolExecutor.java:642)
    at java.base/java.lang.Thread.run(Thread.java:1583)
E5 observed=IllegalStateException completedTasks=2 poolSize=1
ASSERT E5 OK expect observed=IllegalStateException completedTasks=2 poolSize=1
RESULT PASS E5
--- NEG (expected to fail) ---
== NEG 负样本（故意失败） ==
ASSERT NEG FAIL expect corePoolSize=99（实际应为 1，本实验必须失败）
RESULT FAIL NEG
PASS: E1-E5 all exit 0, NEG exits non-zero
```

脚本最终退出码：`0`。

## 首次运行失败与修正（复盘）

第一版实验的 E1/E2/E3 断言失败，但**观测值与预期一致**。排查后确认：预测条件写错了——阻塞任务进入队列后不会执行，`started` 计数不会归零。

| 实验 | 错误预测 | 修正后 |
|---|---|---|
| E1 | 等待 `started==0`（以为 3 个都启动） | 等待 `started==1`（第 3 个在队列） |
| E2 | 前 4 个后等待 `started==1` | 等待 `started==3`（只有 2 个启动） |
| E2 | 第 5 个后等待 `started==0` | 等待 `started==2`（第 5 个触发第 3 线程） |
| E3 | 等待 `started==0` | 等待 `started==1`（第 2 个在队列） |

E4 使用 `SynchronousQueue`，两个任务都进入工作线程，因此 `started==0` 原本就正确。修正后重新编译运行，全部通过。

**教训**：断言必须基于真实状态与调用链，不能基于“任务提交了就等于执行了”的想象；先写预测再运行，才能发现这类错误。

## 局限与待补

- 本实验只验证单机机制，**不是**容量压测；没有吞吐、P99、内存占用与拒绝率曲线。
- E5 的异常堆栈是预期输出，不是实验失败。
- `largestPoolSize`、线程命名、JFR 观测尚未纳入，留待 L-P1 后续专题。
- 机器 PASS 只说明资产通过；个人是否达到 L4 仍需 [学习者提交与评审](../../../01-roadmap/assessment-standard.md)。
