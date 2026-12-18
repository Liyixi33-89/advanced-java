# 线程池实验室：ThreadPoolExecutor 行为验证

> 状态：**PASS**（E1～E5 退出码 0，NEG 非零）。这是机制实验，不是容量压测。

## 环境

- JDK：Temurin OpenJDK 21.0.12.1（`javac -version` → 21.0.12.1）
- OS：Windows 11
- 依赖：**仅 JDK 标准库**，不下载第三方库；符合 [版本政策](../../../00-governance/version-policy.md)

## 文件

| 路径 | 说明 |
|---|---|
| `src/main/java/lab/threadpool/ThreadPoolLab.java` | 唯一实验代码 |
| [verify-thread-pool.ps1](../../../tools/verify-thread-pool.ps1) | 编译 + 运行 + 精确退出码判定 |
| [pom.xml](pom.xml) | JDK 21 Maven 编译打包入口；无第三方 Java 库 |
| [verification.md](verification.md) | 真实验证报告，含首次失败与修正 |

## 运行

在仓库根目录执行：

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-thread-pool.ps1
```

也可以单独运行某个实验：

```powershell
javac -encoding UTF-8 -d 10-projects\project-04-performance-lab\thread-pool\.build\classes 10-projects\project-04-performance-lab\thread-pool\src\main\java\lab\threadpool\ThreadPoolLab.java
java -cp 10-projects\project-04-performance-lab\thread-pool\.build\classes lab.threadpool.ThreadPoolLab E1
```

编译产物与原始 stdout/stderr 在 `.build/classes`、`.build/logs`，已由 [.gitignore](../../../.gitignore) 排除，不提交。脚本对子进程设置 30 秒上限；E5 的预期异常不会中断 PowerShell，但实验失败仍非零退出。

### Maven Demo（离线构建）

```powershell
mvn -o -B -f 10-projects/project-04-performance-lab/thread-pool/pom.xml verify
java '-Dstdout.encoding=UTF-8' '-Dstderr.encoding=UTF-8' -cp 10-projects/project-04-performance-lab/thread-pool/target/classes lab.threadpool.ThreadPoolLab all
```

Maven `verify` 现在会真正执行 JUnit Jupiter 5.12.2 的 7 个行为测试（Surefire `Tests run: 7, Failures: 0`）；Java main 与 PowerShell 验证器仍保留，三者都要通过（详见 [验证报告](verification.md)）。
测试依赖仅 test scope，运行代码无第三方 Java 依赖。若离线插件/依赖不可用报告 BLOCKED，不自动下载新依赖。JUnit 仅覆盖当前 E01 机制，不代表 E02～E12 已实现；详见 [实验路线](../experiment-roadmap.md)。

## 实验矩阵

| 实验 | 验证点 | 通过条件 |
|---|---|---|
| E1 | core 未满时直接建线程 | `poolSize=2, queue=1, rejected=0` |
| E2 | 队列优先于扩容 | 4 个任务 `(2,2)`；第 5 个 `(3,2)` |
| E3 | 队列满且达 max 时拒绝 | `rejected=1, poolSize=2, queue=1` |
| E4 | 非 core 线程空闲回收 | `peak=2 → after=1` |
| E5 | `execute()` 任务异常可见、线程被替换 | 观察到 `IllegalStateException`，`completedTasks=2`，前后 Thread 身份不同 |
| NEG | 验证脚本能检测失败 | 故意断言 `corePoolSize==99`，必须非零退出 |

## 判定方式

每个实验用断言打印 `ASSERT <name> OK/FAIL`，最终以**进程退出码**判定：E1～E5 必须为 0；NEG 必须恰好为 1，且输出 `ASSERT NEG FAIL`，避免把类找不到、运行崩溃等意外非零当成有效负样本。脚本汇总失败项，任一项失败即整体非零退出。

## 边界

- 阻塞任务使用 `CountDownLatch`，等待条件基于**真实进入工作线程的数量**；队列中的任务不会执行，首次实验曾因此误判。
- 本实验没有压测、没有 QPS / P99 / 内存占用结论，不能推导容量或生产可用性。
- 知识来源见 [线程池知识文档](../../../02-java-advanced/thread-pool/thread-pool-executor.md)。
