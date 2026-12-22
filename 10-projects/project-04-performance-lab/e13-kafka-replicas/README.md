# E13 · Kafka 多副本与 broker 宕机演练

> 状态：**PASS**（本机 3 节点 KRaft 机制实验，个人能力待评审）。不是生产集群/多机房验证。

## 目标

在 3 节点 KRaft 集群（3 broker + 3 controller）上验证 `rf=3`、`min.insync.replicas=2`、`acks=all` 下的副本语义：
broker 宕机 → ISR 收缩 / leader 切换 → 仍可写入 → 消息不丢 → 重启后 ISR 恢复。

## 预测（运行前）

- 初始 3 分区 ISR 均为 3；
- kill node1 后 ISR 收缩到 2（`replica.lag.time.max.ms=5000`），leader 切到其他节点；
- 宕机期间 `acks=all` 仍成功（2 ISR ≥ min.insync.replicas=2）；
- 已写入的 200 条消息全部可消费；
- node1 重启后 ISR 恢复 3。

## 运行方式

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e13-kafka-replicas.ps1
```

脚本自动：生成 clusterId → `StorageTool format` 3 节点 → 启动 3 个 `kafka.Kafka` 进程（19092/19094/19096）→ 编译并运行 `lab.kafka.KafkaReplicaFailoverLab` → 清理进程。
（Windows 上 Kafka 自带 `.bat` 依赖 `wmic`，故脚本直接用 `java -cp libs/* kafka.Kafka`，不调用 bat。）

## 断言

`initialIsr3`、`producedBefore==100`、`killedNode1`、`isrShrunkTo2`、`leaderMovedOffNode1`、`produceAfterKillWithAcksAll==100`、`allMessagesConsumed==200`、`isrRestoredTo3`。

## 边界

- 单机 3 进程模拟 3 节点（同一台机器，共享磁盘/CPU/OS 故障域）；**不是**真实网络分区或多机房。
- 未测：unclean leader election、`acks=1`/`acks=0` 丢数据对比、ISR 抖动、磁盘故障、跨可用区延迟。
- 结果只证明 KRaft 多副本机制在本机可复现，不代表生产容量/可用性。
- 实际输出见 [verification.md](verification.md)。
