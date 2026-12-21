---
topic-id: threadlocal-memory-leak
stage: L-P1
status: draft
target-level: L4
evidence: theory + source-verified
env: Temurin OpenJDK 21.0.12.1 / Windows 11
prerequisites:

  - ../../01-roadmap/phase-plan.md
  - ../java-memory-model/jmm-visibility.md
updated: 2026-12-21
---

# ThreadLocal 内存泄漏与线程上下文

## 学习目标

能解释 `ThreadLocal` 的 `ThreadLocalMap` 弱引用 key、`remove()` 的时机，能判断线程池场景下的泄漏与串数据风险，并能替代设计（MDC/显式上下文）。

## 前置检查

1. `ThreadLocalMap` 的 key 是什么引用类型？value 呢？
2. 为什么线程池中必须 `remove()`？不 remove 会怎样？
3. ThreadLocal 为什么可能造成“上一个请求的数据出现在下一个请求”？
4. InheritableThreadLocal 与线程池有什么冲突？
5. 虚拟线程下 ThreadLocal 有什么额外风险？

## 原理与架构

- 每个 `Thread` 有 `ThreadLocalMap`（`ThreadLocal.ThreadLocalMap`），Entry 的 key 是 `WeakReference<ThreadLocal<?>>`，value 是强引用。
- 当 ThreadLocal 对象无强引用时 key 会被回收，但 Entry value 仍被线程强引用 → 若线程长期存活（线程池），value 泄漏；且 hash 冲突/过期 slot 需要清理，否则累积。
- `set/get/remove` 会做部分清理，但不可依赖；业务必须在 `finally` 中 `remove()`。
- 线程池复用线程 → 未清理的值会泄露给下一个任务（上下文串数据）。
- `InheritableThreadLocal` 只在创建子线程时复制，线程池线程不会继承新值；需要使用 `TransmittableThreadLocal` 或显式传递。

## 源码定位

JDK 21 `java.lang.ThreadLocal` 与 `ThreadLocal.ThreadLocalMap`（`java.base/java/lang/ThreadLocal.java`）。未逐行核对，机制为 JDK 8+ 通用实现。

## 最小实现

当前无 ThreadLocal 实验。计划：线程池中设置 ThreadLocal 不 remove，复用线程观察值残留；再对比 remove 修复（计划，未实现）。

## 业务场景

- 适用：请求级上下文（traceId、userId）、非线程安全工具（SimpleDateFormat，但更好用 DateTimeFormatter）。
- 不适用：线程池中的长期数据缓存；跨线程传递依赖框架支持（MDC 需 TaskDecorator）。
- 规模：大量线程池/虚拟线程时 ThreadLocal 内存放大。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 线程池未 remove | 内存泄漏/串数据 | `try/finally remove()` |
| 放大对象（大 List/连接） | 泄漏严重 | 不放重对象 |
| 异步线程丢失 MDC | traceId 缺失 | TaskDecorator 传递并清理 |
| InheritableThreadLocal + 池 | 继承值过期 | TransmittableThreadLocal/显式参数 |

## 性能

ThreadLocal 访问是线程内数组定位，开销低；但清理不当造成内存/GC 问题。未做基准。

## 方案权衡

| 方案 | 收益 | 代价 | 适用 |
|---|---|---|---|
| ThreadLocal | 无锁上下文 | 清理不当泄漏 | 线程内请求上下文 |
| 参数显式传递 | 无泄漏 | 方法签名冗长 | 可追溯性强 |
| MDC（底层 ThreadLocal） | 日志上下文 | 异步需装饰 | 日志 traceId |

## 项目映射

- [交易项目](../../10-projects/project-01-trading-platform/README.md) 的 TraceId/用户上下文需在入口设置、finally 清理，异步/MQ 透传。
- [性能实验室 E01](../../10-projects/project-04-performance-lab/thread-pool/README.md) 的 MdcTaskDecorator 设计对应本项目。

## 验收

- 资产：本文 draft，无实验。
- 个人：能解释弱引用 key 与强引用 value 的泄漏链，并给出线程池 remove 方案。

## 演进与复盘

遗留：补充 ThreadLocal 复用泄漏实验；未测虚拟线程 ThreadLocal 内存放大。
