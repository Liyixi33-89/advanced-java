# 性能实验室实验路线（E01～E12）

> 每个实验必须按 **预测 → 实现 → 测试 → 观测 → 结果 → 复盘** 闭环，不能把简单 Demo 的执行时间当作生产压测数据。
> 当前只有 E01（ThreadPoolExecutor）已运行并通过行为断言；E02～E12 仅规划，状态 `NOT_RUN`。每次只推进一个实验，完成后再进入下一个。

| 编号 | 实验 | 目标 | 状态 | 入口/待补 |
|---|---|---|---|---|
| E01 | 线程池运行机制 | core/queue/max/拒绝/回收/异常替换 | PASS（资产；个人待评审） | [thread-pool](thread-pool/README.md) / [报告](thread-pool/verification.md) |
| E02 | JMM 与可见性 | happens-before、竞态、volatile/synchronized | NOT_RUN | 待建；需先完成 [JMM](../../02-java-advanced/java-memory-model/README.md) |
| E03 | 锁竞争 | 无锁/偏向/轻量/重量锁或 CAS 竞争与吞吐 | NOT_RUN | 待建；依赖实验 E02 |
| E04 | CPU 飙高 | async-profiler/JFR + 火焰图定位热点 | NOT_RUN | 待建；需工具链 |
| E05 | 内存泄漏 | Heap Dump、MAT 引用链 | NOT_RUN | 待建；需 MAT/JDK 工具 |
| E06 | GC 分析 | G1/ZGC 日志与停顿对比 | NOT_RUN | 待建；需多组 JVM 参数 |
| E07 | 虚拟线程 | 虚拟线程与传统线程池资源边界 | NOT_RUN | 待建；JDK 21 可做 |
| E08 | MySQL 慢 SQL | EXPLAIN、索引与深分页 | NOT_RUN | 待建；需 MySQL（不做本地假数据） |
| E09 | Redis 缓存 | 热点、穿透/击穿/雪崩与一致性 | NOT_RUN | 待建；需 Redis |
| E10 | Kafka 消息积压 | 分区数、消费者并发与消费延迟 | NOT_RUN | [kafka-mechanics](../../05-middleware-architecture/kafka/kafka-mechanics.md)；需 Kafka 集群 |
| E11 | 分布式故障 | 超时、重复消息、恢复与幂等 | NOT_RUN | 待建；需双实例与故障注入 |
| E12 | 压力测试 | 吞吐、P50/P95/P99、拒绝率、容量 | NOT_RUN | 待建；需明确负载模型与硬件记录 |

## 统一实验契约

1. **预测**：先写下预期行为、边界条件与失败信号，提交前不改预测结果。
2. **实现**：最小可运行 Demo，标明 JDK/组件版本、启动命令、资源清理方式。
3. **测试**：断言成功路径与至少一个失败/负样本；负样本必须按预期失败（非零退出或明确失败断言）。
4. **观测**：记录指标（延迟分布、吞吐、CPU、内存、GC、错误率、队列 lag 等——按实验选择，不伪造）。
5. **结果**：原始输出/报告路径；未运行即 `NOT_RUN`，环境缺失即 `BLOCKED`，失败即 `FAIL`。
6. **复盘**：根因、陷阱、改进、遗留；学习者独立完成后才更新 [能力等级](../../01-roadmap/assessment-standard.md)。

## 当前不做

- 不把 E02～E12 批量生成未运行的代码。
- 不把单机实验的耗时当作生产 QPS/P99。
- 不在没有真实集群的情况下写容量结论。

## 实验产物模板

每个实验目录建议包含：`README.md`（输入/命令）、`src/`、`src/test/`（若引入测试库需走 ADR）、`verification.md`（实际证据）。模板见 [.ai/templates/experiment-report.md](../../.ai/templates/experiment-report.md)。
