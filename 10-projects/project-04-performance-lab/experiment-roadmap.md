# 性能实验室实验路线（E01～E28）

> 每个实验必须按 **预测 → 实现 → 测试 → 观测 → 结果 → 复盘** 闭环，不能把简单 Demo 的执行时间当作生产压测数据。
> 2026-12-18 状态：E01～E12 均已在本地真实运行并通过行为断言；2026-12-22 新增 E13（Kafka 多副本与 broker 宕机演练）PASS。资产 PASS，个人能力待评审。依赖集群的实验（E08 MySQL、E09 Redis、E10/E13 Kafka）使用本机真实服务/临时实例，边界见各自 verification.md。

| 编号 | 实验 | 目标 | 状态 | 入口 |
|---|---|---|---|---|
| E01 | 线程池运行机制 | core/queue/max/拒绝/回收/异常替换 | PASS | [thread-pool](thread-pool/README.md) / [报告](thread-pool/verification.md) |
| E02 | JMM 与可见性 | happens-before、竞态、volatile | PASS | [e02-jmm](e02-jmm/README.md) / [报告](e02-jmm/verification.md) |
| E03 | 锁竞争 | CAS / synchronized / ReentrantLock 吞吐 | PASS | [e03-lock-contention](e03-lock-contention/README.md) / [报告](e03-lock-contention/verification.md) |
| E04 | CPU 飙高 | JFR 采样定位热点 | PASS | [e04-cpu-hotspot](e04-cpu-hotspot/README.md) / [报告](e04-cpu-hotspot/verification.md) |
| E05 | 内存泄漏 | jcmd 直方图、堆转储 | PASS | [e05-memory-leak](e05-memory-leak/README.md) / [报告](e05-memory-leak/verification.md) |
| E06 | GC 分析 | G1 vs ZGC 日志对比 | PASS | [e06-gc-analysis](e06-gc-analysis/README.md) / [报告](e06-gc-analysis/verification.md) |
| E07 | 虚拟线程 | 虚拟线程 vs 平台线程池 | PASS | [e07-virtual-threads](e07-virtual-threads/README.md) / [报告](e07-virtual-threads/verification.md) |
| E08 | MySQL 慢 SQL | 索引、EXPLAIN、深分页/游标分页 | PASS | [e08-mysql-slow-sql](e08-mysql-slow-sql/README.md) / [报告](e08-mysql-slow-sql/verification.md) |
| E09 | Redis 缓存 | 热点读取、负缓存、TTL | PASS | [e09-redis-cache](e09-redis-cache/README.md) / [报告](e09-redis-cache/verification.md) |
| E10 | Kafka 消息积压 | 分区、消费并行与延迟 | PASS | [e10-kafka-backlog](e10-kafka-backlog/README.md) / [报告](e10-kafka-backlog/verification.md) |
| E11 | 分布式故障 | 超时、幂等重试、Fencing Token | PASS | [e11-distributed-faults](e11-distributed-faults/README.md) / [报告](e11-distributed-faults/verification.md) |
| E12 | 压力测试 | 成功吞吐、P50/P95/P99、错误率 | PASS（单机微基准） | [e12-load-testing](e12-load-testing/README.md) / [报告](e12-load-testing/verification.md) |
| E13 | Kafka 多副本与 broker 宕机 | rf=3、ISR 收缩/leader 切换、acks=all 仍写、消息不丢、重启恢复 | PASS（3 节点 KRaft 单机 3 进程） | [e13-kafka-replicas](e13-kafka-replicas/README.md) / [报告](e13-kafka-replicas/verification.md) |
| E14 | 多节点 etcd 分区演练 | quorum 语义：3/3 可写、2/3 仍可写、1/3 不可写、恢复后恢复 | PASS（3 节点 etcd v3.5.17） | [e14-etcd-quorum](e14-etcd-quorum/README.md) / [报告](e14-etcd-quorum/verification.md) |
| E15 | RocketMQ 事务消息 | 半消息/COMMIT/ROLLBACK/UNKNOWN 回查 | PASS（RocketMQ 5.3.1 单机 NameServer+Broker） | [e15-rocketmq-transaction](e15-rocketmq-transaction/README.md) / [报告](e15-rocketmq-transaction/verification.md) |
| E16 | Spring 事务传播与失效 | REQUIRED/REQUIRES_NEW/NESTED、rollbackFor、自调用/private 失效 | PASS（Spring 6.1.6 + MySQL 8.0.45） | [e16-spring-tx](e16-spring-tx/README.md) / [报告](e16-spring-tx/verification.md) |
| E17 | MySQL MVCC 与隔离级别 | RC/RR 快照、当前读、FOR UPDATE、幻读 | PASS（MySQL 8.0.45 双连接） | [e17-mysql-mvcc](e17-mysql-mvcc/README.md) / [报告](e17-mysql-mvcc/verification.md) |
| E18 | MySQL 死锁与锁等待 | 加锁顺序、1213 死锁、1205 超时、唯一键等待、死锁日志 | PASS（MySQL 8.0.45） | [e18-mysql-deadlock](e18-mysql-deadlock/README.md) / [报告](e18-mysql-deadlock/verification.md) |
| E19 | HikariCP 连接池耗尽与恢复 | 借连接超时、泄漏耗尽、归还恢复、MXBean | PASS（HikariCP 5.0.1 + MySQL） | [e19-hikari-pool](e19-hikari-pool/README.md) / [报告](e19-hikari-pool/verification.md) |
| E20 | Redis 分布式锁正确性 | SET NX PX 互斥、Lua 校验解锁、fencing 拒旧持有者、续期 | PASS（Redis 6379 + Jedis 3.8.0） | [e20-redis-lock](e20-redis-lock/README.md) / [报告](e20-redis-lock/verification.md) |
| E21 | Saga 与 TCC 对比 | Saga 正向/补偿幂等、TCC Try/Confirm/Cancel、空回滚、悬挂 | PASS（MySQL 8.0.45 三库） | [e21-saga-tcc](e21-saga-tcc/README.md) / [报告](e21-saga-tcc/verification.md) |
| E22 | 分布式一致性模型 | 异步副本旧值、读己之写违反/修复、单调读违反/修复、etcd 线性一致 | PASS（MySQL 三库 + etcd） | [e22-consistency-models](e22-consistency-models/README.md) / [报告](e22-consistency-models/verification.md) |
| E23 | Redis 主从切换丢锁 | 复制建立、断开复制后主从双持、无 fencing 覆盖、fencing 拒旧 | PASS（Redis 3.0.504 主从 6390/6391） | [e23-redis-failover-lock](e23-redis-failover-lock/README.md) / [报告](e23-redis-failover-lock/verification.md) |
| E24 | 调度真实网络分区演练 | iptables 阻断节点端口：被隔离节点无法竞选、租约到期多数派重选、少数派不可写、恢复 | PASS（WSL2 + 3 节点 etcd + iptables） | [e24-etcd-network-partition](e24-etcd-network-partition/README.md) / [报告](e24-etcd-network-partition/verification.md) |
| E25 | 配置中心 HTTP 连接级压测 | 200 并发 pull、100 并发长轮询（独立 session + CSRF）、线程不随并发增长 | PASS（配置中心 18081 + MySQL 13306） | [配置 HTTP_LOAD](../project-03-config-governance/HTTP_LOAD.md) |
| E26 | Prometheus 落地（交易项目） | /actuator/prometheus 暴露 JVM/HikariCP/业务指标；真实 Prometheus 抓取 up=1 | PASS（交易 18082 + Prometheus 2.53.2） | [observability](../project-01-trading-platform/observability/README.md) |
| E27 | 配置/调度指标接 Micrometer+Prometheus | ConfigMetrics/SchedulerMetrics 桥接 Counter/Gauge → /actuator/prometheus | PASS（配置 45 项 / 调度 44 项） | [配置](../project-03-config-governance/verification.md) / [调度](../project-02-distributed-scheduler/verification.md) |
| E28 | 配置/调度 Prometheus 采集 + 告警 + SLO | prometheus.yml + alerts.yml（promtool 校验 6/7 条）+ SLO.md；配置中心 Basic 认证抓取 up=1 | PASS（真实 Prometheus 2.53.2） | [配置 observability](../project-03-config-governance/observability/README.md) / [调度 observability](../project-02-distributed-scheduler/observability/README.md) |

统一验证入口：`powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e02-e12.ps1`（E10 需要 Kafka 9092，E08 需要 MySQL 13306，E09 需要 Redis 6379；依赖缺失标记 BLOCKED）。
E13 独立入口：`powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e13-kafka-replicas.ps1`（脚本自启 3 节点 KRaft，不依赖 9092）。
E14 独立入口：`powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e14-etcd-quorum.ps1`（脚本自启 3 节点 etcd，不依赖 2379）。
E15 独立入口：`powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e15-rocketmq.ps1`（脚本自启 NameServer/Broker，依赖 m2 的 rocketmq 5.3.1 与 `.session_tmps/rocketmq/cp.txt`）。
E16 独立入口：`powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e16-spring-tx.ps1`（依赖 MySQL 13306 与 m2 的 Spring 6.1.6）。
E17/E18 独立入口：`powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e17-e18-mysql.ps1`（依赖 MySQL 13306）。
E19 独立入口：`powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e19-hikari.ps1`（依赖 MySQL 13306）。
E20 独立入口：`powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e20-redis-lock.ps1`（依赖 Redis 6379）。
E21 独立入口：`powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e21-saga-tcc.ps1`（依赖 MySQL 13306）。
E22 独立入口：`powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e22-consistency-models.ps1`（依赖 MySQL 13306 + etcd 2379）。
E23 独立入口：`powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e23-redis-failover-lock.ps1`（脚本自启 Redis 主从 6390/6391）。
E24 独立入口：`powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e24-etcd-network-partition.ps1`（WSL2 root 内运行，需 iptables + etcd）。
E25 独立入口：`powershell -NoProfile -ExecutionPolicy Bypass -File tools/e25-config-http-load.ps1`（依赖配置中心 jar 与 MySQL 13306）。
E26 独立入口：`powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e26-prometheus.ps1`（依赖交易 jar 与 MySQL 13306；可选 `-PrometheusExe` 做真实抓取）。

## 统一实验契约

1. **预测**：先写下预期行为、边界条件与失败信号，提交前不改预测结果。
2. **实现**：最小可运行 Demo，标明 JDK/组件版本、启动命令、资源清理方式。
3. **测试**：断言成功路径与至少一个失败/负样本；负样本必须按预期失败（非零退出或明确失败断言）。
4. **观测**：记录指标（延迟分布、吞吐、CPU、内存、GC、错误率、队列 lag 等——按实验选择，不伪造）。
5. **结果**：原始输出/报告路径；未运行即 `NOT_RUN`，环境缺失即 `BLOCKED`，失败即 `FAIL`。
6. **复盘**：根因、陷阱、改进、遗留；学习者独立完成后才更新 [能力等级](../../01-roadmap/assessment-standard.md)。

## 当前不做

- 不把单机实验的耗时当作生产 QPS/P99。
- 不在没有真实集群的情况下写容量结论。
- E08/E09/E10 使用本机服务或临时单节点实例，不等于生产集群压测；E13 为单机 3 进程 KRaft，不是真实网络分区/多机房。

## 实验产物模板

每个实验目录建议包含：`README.md`（输入/命令）、`src/`、`src/test/`（若引入测试库需走 ADR）、`verification.md`（实际证据）。模板见 [.ai/templates/experiment-report.md](../../.ai/templates/experiment-report.md)。
