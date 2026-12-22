---
topic-id: bottleneck-analysis-guide
stage: L-P4
status: draft
target-level: L5
evidence: theory + experiment
env: Temurin 21.0.12.1 / Windows 11 / 16 CPU；实验 E03/E04/E05/E08/E12
prerequisites:
  - ../README.md
  - ../profiling/profiling-jfr-heap.md
  - ../load-testing/load-testing-methodology.md
updated: 2026-12-22
---

# 瓶颈分析：从现象到根因的排查路径

## 学习目标

能按「现象 → 分层假设 → 采集证据 → 验证假设 → 修复复测」的路径定位瓶颈，能区分 CPU、内存、锁竞争、IO、GC、下游依赖与排队各自的表现特征，能避免「凭直觉调参」。

## 前置检查

1. 面对「接口变慢」，你会按什么顺序排查？
2. 线程池队列堆积与下游变慢，如何区分谁是瓶颈？
3. CPU 使用率高就一定是计算瓶颈吗？（用户态高 vs 系统态高）
4. 锁竞争在剖析数据里如何体现？
5. 如何证明「这个改动确实解决了瓶颈」？

## 原理与架构

- **方法论**：`现象（延迟/吞吐/错误）→ 分层假设（入口/线程池/CPU/内存/GC/锁/IO/下游/DB）→ 采集证据（指标/JFR/日志/EXPLAIN/GC 日志）→ 验证 → 修复 → 复测对比基线`。
- **典型特征**：
  - CPU 用户态高：计算热点（JFR `ExecutionSample` 热点栈，见 E04）；
  - 内存持续上涨：泄漏/大对象/无界缓存（`jcmd GC.class_histogram`、堆转储，见 E05）；
  - 锁竞争：吞吐随并发上升不再增长，`jstack`/JFR 可见 BLOCKED/锁等待（见 E03 的 AtomicLong/synchronized/ReentrantLock 对比）；
  - IO/DB 慢：EXPLAIN 显示全表扫描/大 rows（见 E08：索引前 rows=100020 → 索引后 rows=40）；
  - 排队/尾部延迟：队列深度上升、P99 远高于 P50（见 E12：P50=12ms、P95=21ms、P99=1055ms，尾部来自客户端排队）。
- **误区**：
  - 只看平均值掩盖尾部；
  - 盲目扩线程/调大连接池（下游是瓶颈时只会加重）；
  - 未建立基线就调参，无法判断收益；
  - 用 GC 调参掩盖内存泄漏。
- **复测**：同一口径（相同硬件/负载/数据）对比优化前后指标；压测报告须含硬件与局限。

```mermaid
flowchart LR
  P[现象] --> H[分层假设]
  H --> E[采集证据]
  E --> V{假设成立?}
  V -->|否| H
  V -->|是| F[修复]
  F --> R[复测对比基线]
```

## 源码定位

概念 + 实验；未核对 JDK/MySQL 源码。

## 最小实现

- E03 锁竞争：4 线程 × 100000 次自增，AtomicLong/synchronized/ReentrantLock 计数均等于 400000（见 [E03 验证](../../10-projects/project-04-performance-lab/e03-lock-contention/verification.md)）。
- E04 CPU 热点：JFR 记录 472 次 `ExecutionSample`，热点样本落在 `CpuHotspotLab.main` 第 19 行（见 [E04 验证](../../10-projects/project-04-performance-lab/e04-cpu-hotspot/verification.md)）。
- E05 内存泄漏：`[B` 字节数 50487456、堆转储 70296879 字节（见 [E05 验证](../../10-projects/project-04-performance-lab/e05-memory-leak/verification.md)）。
- E08 索引与深分页：索引前 `type=index rows=100020` → 索引后 `type=ref rows=40`、游标分页 `type=range`（见 [E08 验证](../../10-projects/project-04-performance-lab/e08-mysql-slow-sql/verification.md)）。
- E12 压测尾部：`qps=1806.1 P50=12ms P95=21ms P99=1055ms`，为客户端排队尾部（见 [E12 验证](../../10-projects/project-04-performance-lab/e12-load-testing/verification.md)）。

## 业务场景

- 适用：延迟升高、吞吐下降、CPU/内存异常、Full GC 频发、接口偶发超时。
- 不适用：没有可观测数据的系统（先补监控/日志/指标，再谈定位）。
- 规模：单机实验只能验证方法；真实链路需压测环境与真实数据。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 只看平均值 | 尾部问题被掩盖 | 看 P95/P99 与队列 |
| 盲目扩线程/连接池 | 下游更慢 | 先确认瓶颈在哪层 |
| 无基线 | 无法证明有效 | 优化前记录基线 |
| 用 GC 调参掩盖泄漏 | 根因未除 | 先 histogram/heap dump |
| 压测机与被压机同机 | 结果失真 | 分离/说明局限 |
| 样本不足 | 结论误判 | 延长采样/多轮验证 |

## 性能

本专题给出的是方法；各实验数据仅代表本机微基准（16 CPU/Windows 11/JDK 21），不可外推生产容量。

## 方案权衡

| 方案 | 收益 | 代价 | 适用 |
|---|---|---|---|
| 指标+JFR+EXPLAIN 组合排查 | 定位准确 | 需工具与经验 | 通用 |
| 只看监控面板 | 快 | 无法定位代码级热点 | 初步判断 |
| 直接调参试错 | 无需工具 | 慢且易误判 | 不推荐 |

## 项目映射

- 性能实验室 E03～E12：[README](../../10-projects/project-04-performance-lab/thread-pool/README.md)
- [交易项目](../../10-projects/project-01-trading-platform/README.md)：T-P3 压测与瓶颈分析（未开始）。

## 验收

- 机器：`powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e02-e12.ps1`，报告 PASS。
- 个人：能对一个慢接口写出「假设—证据—验证—复测」完整排查过程。

## 演进与复盘

遗留：未在真实业务链路做端到端瓶颈定位；无生产级指标/追踪数据。
