# 实验报告：ThreadPoolExecutor 试点

> 下方 2026-12-08 为历史提交记录。2026-12-09 复核发现旧 PowerShell 脚本不能按原命令通过；当前结论以本文末尾的续作复核和原始输出为准。机器验证不改变个人学习状态。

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

## 2026-12-09 续作复核（当前结论）

### 范围和环境

保留远端 `571fde6` 历史，不覆盖既有提交。恢复缺失文件，补齐 83 个主题 README（仅索引，无批量知识正文）、Maven Demo 和验证工具。
Windows PowerShell 5.1，Temurin 21.0.12.1，Maven 3.9.14。个人进度保持 not_started/待评估，三大项目仍 planned。

### 实际失败与修正

1. 旧脚本的 `java -version 2>&1` 在 Stop 模式产生 NativeCommandError，整体验证退出 1。改用 .NET Process 独立捕获 stdout/stderr 并读取退出码。
2. 初次 Start-Process 改法获取的 ExitCode 为空，验证退出 1；改用同一 Process 实例等待并读取，日志完整保留。
3. Windows Java 输出流仍可能使用本机编码；指定 `stdout.encoding/stderr.encoding=UTF-8`，修复中文日志乱码。
4. Maven antrun 试跑退出 1：离线缺 `org.apache.ant:ant:1.10.12`；未下载，移除该额外插件。最终 Maven 只编译打包，不能称 Surefire/JUnit 测试通过。
5. 命令行未加引号的 `-Dstdout.encoding` 被 PowerShell 拆分，出现找不到主类 `.encoding=UTF-8`；README 改为带引号参数后实际通过。
6. E5 原先只看后继任务完成，不能直接证明线程替换且计数读取有竞态。增加前后 Thread 身份断言和完成计数有界等待，单独复跑十轮退出码均 0。

### 最终检查

| 检查 | 命令/方式 | 结果 |
|---|---|---|
| 仓库结构 | `python tools/check_repository.py` | PASS，含断链、越界、绝对链接、围栏类型/长度反向自测 |
| 原生编译与实验 | `powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-thread-pool.ps1` | 退出 0；E1～E5 各 0；NEG 恰为 1 且命中预期断言 |
| Maven 构建 | `mvn -o -B -f 10-projects/project-04-performance-lab/thread-pool/pom.xml verify` | BUILD SUCCESS，退出 0；日志明确 No tests to run |
| Maven 产物实验 | `java '-Dstdout.encoding=UTF-8' '-Dstderr.encoding=UTF-8' -cp 10-projects/project-04-performance-lab/thread-pool/target/classes lab.threadpool.ThreadPoolLab all` | 退出 0，E1～E5 断言成立 |
| E5 稳定性 | 单独运行十轮 | 退出码 0,0,0,0,0,0,0,0,0,0 |
| 源码锚点 | 本机 `lib/src.zip` | execute 1339、addWorker 901、runWorker 1123、processWorkerExit 997、container.start 953，均匹配 |

### 原始输出（本轮最终原生验证）

以下 stdout/stderr 分开原样保留，JDK 输出不包含用户凭据；编译目录和完整日志在 `.build/logs`，不提交生成产物。

#### jdk（退出码 0）

stderr:

```text
openjdk version "21.0.12.1" 2026-08-18 LTS
OpenJDK Runtime Environment Temurin-21.0.12.1+1 (build 21.0.12.1+1-LTS)
OpenJDK 64-Bit Server VM Temurin-21.0.12.1+1 (build 21.0.12.1+1-LTS, mixed mode, sharing)
```

#### compile（退出码 0）

stdout/stderr 均为空，编译成功。

#### E1（退出码 0）

stdout:

```text
== E1 core 线程按需创建 ==
E1 observed poolSize=2 queue=1 started=1 rejected=0
ASSERT E1 OK expect poolSize=2 queue=1 rejected=0
RESULT PASS E1
```

#### E2（退出码 0）

stdout:

```text
== E2 队列优先于扩容 ==
E2 after4 poolSize=2 queue=2
E2 after5 poolSize=3 queue=2
ASSERT E2 OK expect after4(2,2) after5(3,2)
RESULT PASS E2
```

#### E3（退出码 0）

stdout:

```text
== E3 拒绝策略触发 ==
REJECTED task=lab.threadpool.ThreadPoolLab$$Lambda/0x000001d6ee006250@16b98e56
E3 rejected=1 poolSize=2 queue=1
ASSERT E3 OK expect rejected=1 poolSize=2 queue=1
RESULT PASS E3
```

#### E4（退出码 0）

stdout:

```text
== E4 非 core 线程回收 ==
E4 peak=2 after=1
ASSERT E4 OK expect peak=2 after=1
RESULT PASS E4
```

#### E5（退出码 0）

stdout:

```text
== E5 任务异常与线程替换 ==
E5 observed=IllegalStateException completedTasks=2 poolSize=1 replaced=true
ASSERT E5 OK expect observed=IllegalStateException completedTasks=2 poolSize=1 replaced=true
RESULT PASS E5
```

stderr:

```text
Exception in thread "e5-1" java.lang.IllegalStateException: lab-exception
	    at lab.threadpool.ThreadPoolLab.lambda$experiment5$7(ThreadPoolLab.java:176)
    at java.base/java.util.concurrent.ThreadPoolExecutor.runWorker(ThreadPoolExecutor.java:1144)
    at java.base/java.util.concurrent.ThreadPoolExecutor$Worker.run(ThreadPoolExecutor.java:642)
    at java.base/java.lang.Thread.run(Thread.java:1583)
```

#### NEG（退出码 1）

stdout:

```text
== NEG 负样本（故意失败） ==
ASSERT NEG FAIL expect corePoolSize=99（实际应为 1，本实验必须失败）
RESULT FAIL NEG
```

### 局限

仅机制断言，不是压测、容量、SLO 或用户能力证明。83 个新增 README 仅表示目录已建设，其正文和个人学习均未开始。
Maven 不运行 JUnit；行为测试必须单独执行验证脚本。原始 E5 异常是预期，NEG 失败是正确性检查，不将它们误报为正常实验失败。
