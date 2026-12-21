---
topic-id: jmm-visibility
stage: L-P1
status: experimentally-verified
target-level: L4
evidence: theory + experiment
env: Temurin OpenJDK 21.0.12.1 / Windows 11；实验在 10-projects/project-04-performance-lab/e02-jmm
prerequisites:

  - ../../01-roadmap/phase-plan.md
  - README.md
updated: 2026-12-21
---

# Java 内存模型：可见性、竞态与 happens-before

## 学习目标

能预测多线程读写共享变量何时出现丢失更新/不可见，能判断一个并发操作是否需要 `volatile`、`synchronized` 或原子类，并能用最小实验验证结论。

## 前置检查

1. `volatile` 能保证 `i++` 的原子性吗？为什么？
2. 两个线程都先读到 0 再各自写 1，最终值是多少？
3. `synchronized` 除了互斥，还提供什么内存语义？
4. `Thread` 启动前的写入为什么对线程内可见？
5. 什么情况下会出现“线程永远看不到停止标志”？

> 先自己作答，答不出写“待确认”。

## 原理与架构

- **JMM 抽象**：每个线程有工作内存（抽象概念，不是硬件缓存），共享变量在主内存；读写通过 happens-before 规则建立可见性。
- **happens-before 六条基础规则**（JLS §17.4.5）：程序顺序、监视器锁释放→获取、`volatile` 写→读、线程 `start()`→线程内动作、线程内动作→`join()` 返回、传递性。
- **竞态**：读-改-写不是原子操作；两个线程都读到旧值再写回会丢失更新。
- **volatile**：保证可见性与有序性（禁止特定重排），**不**保证复合操作原子性。
- **synchronized / Lock**：互斥 + 释放时把写刷回主内存、获取时从主内存读，建立 happens-before。
- **原子类**：`AtomicInteger` 通过 CAS 保证单变量原子操作。
- **final 字段**：构造完成后正确发布时可保证可见性。

```mermaid
flowchart LR
  A[Thread A: x=1] -->|volatile 写 / 释放锁| M[(Main Memory)]
  M -->|volatile 读 / 获取锁| B[Thread B: 读 x]
```

## 源码定位

- `java.lang.Thread#start/#join`（JDK 21.0.12.1，`java.base/java/lang/Thread.java`）建立启动与完成后可见性；`volatile` 字段由 JVM 内存屏障实现，不是 Java 方法。
- 未在本文引用具体 AQS/Unsafe 源码行号，避免跨版本照搬。

## 最小实现

实验代码：[E02 JMM](../../10-projects/project-04-performance-lab/e02-jmm/README.md)（`lab.jmm.JmmLab`）。
包含三个确定性断言：

- 两个线程先读 0 再各自写 `seen+1` → 最终 `1`（丢失更新）；
- `static volatile stopFlag` 写后另一线程退出；
- 8 线程各 20000 次普通 `++` 丢更新，`AtomicInteger` 精确 `160000`。

## 业务场景

- 适用：并发开关/状态标志用 `volatile`；计数器用 `AtomicLong`；复合状态更新用锁或单线程写。
- 不适用：`volatile` 不能保护 `i++`、检查后执行、多个变量的一致性组合。
- 规模：状态机、缓存刷新标志、限流开关等。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 用 `volatile` 做 `i++` | 丢更新 | 改原子类或加锁 |
| 非 volatile 停止标志 | 可能永不退出（不可保证复现） | `volatile` / 原子布尔 / 中断 |
| 双重检查锁定未写 `volatile` | 可能看到部分构造对象 | 静态内部类或 volatile |
| 多变量更新非原子 | 读到不一致组合 | 锁/不可变对象/版本号 |

## 性能

`volatile` 写/读有内存屏障开销；锁竞争有阻塞与上下文切换。实验只做正确性断言，未做微基准，不写吞吐结论。需要时在 E02 基础上单独测 `volatile` vs `AtomicLong` vs 锁吞吐。

## 方案权衡

| 方案 | 收益 | 代价 | 适用 |
|---|---|---|---|
| `volatile` | 轻量可见性 | 不保证原子性 | 单写多读标志 |
| `synchronized` / `Lock` | 互斥+可见性 | 竞争成本 | 复合状态更新 |
| `Atomic*` | 无锁原子单变量 | CAS 失败重试、ABA 风险 | 计数器、状态位 |

## 项目映射

- [交易项目](../../10-projects/project-01-trading-platform/README.md) 的库存/状态更新应使用数据库条件更新或分布式方案，不依赖 JMM 原子类跨进程；JMM 只用于进程内热点标志。
- [E02 实验](../../10-projects/project-04-performance-lab/e02-jmm/README.md) 是唯一实现载体。

## 验收

- 资产：`tools/check_repository.py` 检查元数据与链接；`tools/verify-e02-e12.ps1` 执行 E02，实际输出见 [E02 verification](../../10-projects/project-04-performance-lab/e02-jmm/verification.md)。
- 个人：能解释三个断言及 `volatile` 与 `AtomicInteger` 的边界，提交独立实验预测与答辩后再评估 L4。

## 演进与复盘

规模增长时共享状态改无共享或单线程写；跨进程一致性不属 JMM，转数据库/消息方案。遗留：非 volatile 可见性故障无法确定性复现，只能理论解释；未做 JIT 反汇编验证。
