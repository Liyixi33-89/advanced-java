---
topic-id: concurrenthashmap-internals
stage: L-P1
status: draft
target-level: L4
evidence: source-verified + theory
env: Temurin OpenJDK 21.0.12.1 / Windows 11
prerequisites:

  - ../../01-roadmap/phase-plan.md
  - ../java-memory-model/jmm-visibility.md
updated: 2026-12-21
---

# ConcurrentHashMap 内部机制

## 学习目标

能解释 JDK 8+ CHM 为什么不再用分段锁，读操作为什么无锁，`size()` 为什么不是强一致，以及扩容时的并发协作。

## 前置检查

1. CHM 的桶数组是什么类型？为什么用 `Node[]` + `volatile`？
2. 写操作为什么用 `synchronized` 锁桶头而不是全表锁？
3. `size()` 返回的是精确值吗？为什么？
4. 扩容时其他线程如何帮忙迁移？
5. `get()` 为什么不需要加锁？如果读到正在扩容的节点会怎样？

## 原理与架构

- JDK 8：`Node<K,V>[] table`（`volatile`），链表 + 红黑树（树化阈值 8、退化 6）。
- 读：`get()` 无锁，靠 `Node.val` 和 `next` 的 `volatile` 可见性；遇到 `ForwardingNode` 则到新表查。
- 写：`putVal` 对空桶 CAS 放置；非空桶 `synchronized` 锁桶头节点（锁粒度=单桶）；链表/树插入后判断树化。
- 计数：`baseCount` + `CounterCell[]`（类似 LongAdder）分散计数；`size()` 通过 `sumCount` 读取，弱一致，不能作为强一致快照。
- 扩容：`transfer` 把桶迁移到 `nextTable`，迁移完的桶放 `ForwardingNode`（hash=MOVED）；其他线程写碰到 MOVED 会协助扩容。
- 不允许 null key/value（避免并发歧义）。

> 本仓库未做 CHM 源码行号逐条核对，以上为 JDK 8+ 机制概述；以源码为准。

## 源码定位

JDK 21 `java.util.concurrent.ConcurrentHashMap`（`java.base/java/util/concurrent/ConcurrentHashMap.java`）。未在本轮定位具体方法行号，需在使用前阅读对应版本源码。

## 最小实现

当前无 CHM 实验；可在 E02 的并发计数基础上扩展 `ConcurrentHashMap` 与 `HashMap` 并发写对比实验（计划，未实现）。

## 业务场景

- 适用：本地缓存、计数、并发 Map 索引；多线程读多写少。
- 不适用：需要强一致 size、需要事务性多 key 更新（需额外锁/原子结构）。
- 规模：内存占用、扩容期间 GC 压力。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 把 `size()` 当精确值 | 误判 | 用 `mappingCount` 并接受弱一致 |
| 复合操作 `get`+`put` | 竞态 | `compute/computeIfAbsent/merge` 原子方法 |
| 大对象本地缓存 | 内存泄漏 | 有界缓存 + 过期 |
| 依赖迭代一致性 | 弱一致迭代 | 业务容忍 |

## 性能

读基本无锁、写锁桶头；并发度高但仍有内存/GC 成本。未做基准，不写具体吞吐。

## 方案权衡

| 方案 | 并发度 | 一致性 | 适用 |
|---|---|---|---|
| `HashMap` + 全局锁 | 低 | 强 | 小并发 |
| `Collections.synchronizedMap` | 低 | 强 | 简单场景 |
| `ConcurrentHashMap` | 高 | 弱一致单 key 原子 | 并发 Map |
| 无共享/分片 | 最高 | 设计保证 | 热点数据 |

## 项目映射

- [交易项目](../../10-projects/project-01-trading-platform/README.md) 本地缓存可用 Caffeine/CHM，但跨进程一致性必须 Redis/DB 方案。
- [调度项目](../../10-projects/project-02-distributed-scheduler/README.md) 本地分片映射可用 CHM，但分配版本必须持久化。

## 验收

- 资产：本文 draft，无实验。
- 个人：能解释读无锁/写锁桶/扩容协作，并能设计一个复合操作正确的案例。

## 演进与复盘

遗留：补充 CHM 并发读写实验和源码行号核对；未测大 key 内存与 GC 影响。
