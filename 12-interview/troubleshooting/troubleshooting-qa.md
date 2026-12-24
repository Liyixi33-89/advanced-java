---
topic-id: troubleshooting-qa
stage: L-P1
status: draft
target-level: L4
evidence: experiment + theory
env: JDK 21 / MySQL 8.0.45 / Redis 3.0.504 / HikariCP 5.0.1
prerequisites:

  - ../README.md
  - ../../02-java-advanced/performance-analysis/performance-analysis-java.md
updated: 2026-12-24
---

# 排障答辩题：现象 → 根因 → 工具 → 恢复

> 规则：排障回答按「现象 → 分层假设 → 用什么工具证实 → 根因 → 修复 → 回归」；**本仓库没有生产故障经历，所有案例来自实验复现**。

## 排查方法论

### Q1：线上接口变慢，你的排查顺序

1. 看监控（QPS/错误率/P99/CPU/GC/连接池）；
2. 分层定位：应用（线程栈、GC 日志）→ 依赖（DB 慢 SQL、Redis、下游超时）→ 系统（load、iowait、FD）；
3. 用工具证实，不靠猜：jstack、JFR、EXPLAIN、`SHOW ENGINE INNODB STATUS`、`ss`/`netstat`。

- 依据：`02-java-advanced/performance-analysis/performance-analysis-java.md`、`07-performance-engineering/bottleneck-analysis/bottleneck-analysis-guide.md`。

## 有实验证据的排障题

### Q2：CPU 飙高怎么定位

- `top -H` 找线程 → 转十六进制 → `jstack` 找栈；或 JFR 采样看热点方法。
- 证据：[E04 CPU 热点](../../10-projects/project-04-performance-lab/e04-cpu-hotspot/verification.md)。

### Q3：内存持续上涨/泄漏怎么定位

- `jcmd GC.class_histogram` 看对象分布 → `jmap -dump` → MAT 看支配树/引用链。
- 证据：[E05 内存泄漏](../../10-projects/project-04-performance-lab/e05-memory-leak/verification.md)。

### Q4：接口偶发超时，但 CPU 不高，可能是什么

- 连接池耗尽（借连接超时，E19）、锁等待/死锁（E18）、下游慢、GC 停顿（E06）、线程池队列堆积（E01）、网络 `CLOSE_WAIT`/半开连接（network-tcp）。
- 证据：[E19](../../10-projects/project-04-performance-lab/e19-hikari-pool/verification.md) 第 3 个连接 817ms 超时；[E18](../../10-projects/project-04-performance-lab/e18-mysql-deadlock/verification.md) 1205 约 1s；E06 GC 日志。

### Q5：数据库死锁怎么排查

- `SHOW ENGINE INNODB STATUS` 看 `LATEST DETECTED DEADLOCK`（事务持有的锁与被请求的锁）；应用日志中的 1213；修复：固定加锁顺序、缩短事务、重试。
- 证据：E18（相同顺序无死锁、相反顺序触发 1213、死锁日志可见）。

### Q6：数据库锁等待超时（1205）与死锁（1213）怎么区分

- 1205 是等待方自己超时（`innodb_lock_wait_timeout`）；1213 是 InnoDB 检测到环后主动回滚代价小的事务。
- 证据：E18 实测 1205 约 1s、1213 被回滚方报错。

### Q7：连接池耗尽（HikariCP）怎么查

- 现象：`SQLTransientConnectionException: Connection is not available`；查 `activeConnections`/`threadsAwaitingConnection`；常见根因：连接泄漏（借出不还）、长事务（事务内慢查询/RPC）、池太小、DB 连接上限。
- 证据：E19（泄漏耗尽 2/2 失败、归还即恢复）；交易项目曾遇 `maximum-pool-size: 32` 导致 MySQL `Too many connections`（已改 8）。

### Q8：Redis 挂了会怎样

- 限流：Redis 不可达时保守回退（集群配额沿用上次配额/首次取总配额一半，避免流量放大）；配置中心：`publish` 返回 false 降级为仅本地事件、本地长轮询仍被唤醒。
- 证据：交易 `ClusterQuotaClientTest`、配置 `ConfigCp3FaultDrillTest`。

### Q9：Kafka broker 宕机消息会丢吗

- `rf=3`、`min.insync.replicas=2`、`acks=all` 时宕机 1 个仍可写且不丢消息；重启后 ISR 恢复 3。
- 证据：[E13](../../10-projects/project-04-performance-lab/e13-kafka-replicas/verification.md)（3 节点 KRaft 单机 3 进程，非真实网络分区）。

### Q10：etcd 挂了调度会怎样

- Leader 续约失败 → 失去 Leader → 停止 Cron 调度（不产生新执行）；恢复后重新竞选。
- 证据：`EtcdDownAndMetricsTest` + `LeaderLeaseKeeper`。

### Q11：大量 `CLOSE_WAIT` / `TIME_WAIT` 说明什么

- `CLOSE_WAIT` 堆积 = 本端应用没有 `close()`（连接泄漏）；`TIME_WAIT` 多 = 短连接高频开关（需连接复用）。
- 依据：`02-java-advanced/network-tcp/tcp-http-troubleshooting.md`；证据级别：theory（未做独立实验）。

### Q12：容器里被 `OOMKilled` 与堆 OOM 的区别

- `OOMKilled`（exit 137）是 cgroup 内存超限被内核杀（堆 + 堆外 + 线程栈 + 元空间 + Page Cache 等总和）；堆 OOM 是 `OutOfMemoryError: Java heap space`。
- 依据：`02-java-advanced/linux-os/linux-os-basics.md`；证据级别：theory。

## 复盘纪律

- 先止损（限流/降级/回滚）再定位根因；
- 记录时间线、现象、证据、根因、修复、回归；
- 不编造故障与数字（[00-governance/quality-gates.md](../../00-governance/quality-gates.md)）。

## 关联

- [E01～E19 路线](../../10-projects/project-04-performance-lab/experiment-roadmap.md)
- [14-cross-domain/production-incident-management.md](../../14-cross-domain/production-incident-management.md)
