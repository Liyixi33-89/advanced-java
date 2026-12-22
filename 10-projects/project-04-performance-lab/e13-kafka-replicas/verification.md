# 验证报告：E13 · Kafka 多副本与 broker 宕机演练

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-22 |
| 状态 | PASS（资产；个人待评审） |
| 环境 | Windows 11 / amd64 / 16 CPU；Temurin OpenJDK 21.0.12.1；Kafka 4.1.2 KRaft 3 节点（19092/19094/19096，3 broker+3 controller，单机 3 进程） |
| 命令 | `powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e13-kafka-replicas.ps1` |
| 入口 | `lab.kafka.KafkaReplicaFailoverLab` |

## 配置

`process.roles=broker,controller`，`node.id=1..3`，`controller.quorum.voters=1@...,2@...,3@...`，`listeners=PLAINTEXT://127.0.0.1:1909x,CONTROLLER://127.0.0.1:1909x`，`offsets.topic.replication.factor=3`，`transaction.state.log.min.isr=2`，`replica.lag.time.max.ms=5000`，`auto.create.topics.enable=false`。
Topic：`rf=3`、3 分区、`min.insync.replicas=2`；生产者 `acks=all` + `enable.idempotence=true` + `retries=3`。

## 原始输出

```text
E13 clusterId=9-4y2mneSLGXNA-sPIMofQ
E13 pids=28212,40736,2720
E13 topic=lab-e13-replicas-1797921653162 partitions=3 rf=3 min.insync.replicas=2
E13 initialIsr3=true
E13 producedBefore=100
E13 killedPid=28212 killed=true
E13 isrShrunkTo2=true leaderMovedOffNode1=true
E13 producedAfterKill=100 afterKillMs=357
E13 consumedTotal=200 expected=200
E13 restartedNode1=true isrRestoredTo3=true
ASSERT initialIsr3 OK isr=true
ASSERT producedBefore OK produced=100
ASSERT killedNode1 OK pid=28212
ASSERT isrShrunkTo2 OK isr=true
ASSERT leaderMovedOffNode1 OK leaderMoved=true
ASSERT produceAfterKillWithAcksAll OK produced=100
ASSERT allMessagesConsumed OK consumed=200
ASSERT isrRestoredTo3 OK isrRestored=true
RESULT PASS E13
```

## 结论

- 3 副本 ISR=3 初始正常；kill node1 后 ISR 收缩到 2、leader 切离 node1；
- 宕机期间 `acks=all` 写入 100 条全部成功（2 ISR 满足 min.insync.replicas=2）；
- 200 条消息全部可消费（无丢失）；
- 重启 node1 后 ISR 恢复 3。

## 过程中修复的问题

1. `controller.quorum.bootstrap.servers` 格式：该字段只接受 `host:port`（不接受 `id@host:port`），`controller.quorum.voters` 才用 `id@host:port`。
2. PowerShell 5.1 对 UTF-8 无 BOM 脚本按 GBK 解析中文注释导致语法错误 → 添加 BOM（`replace_in_file` 写回会丢 BOM，需重新补）。
3. `javac ... @sources` 在 PS5.1 下传给 native 命令失败 → 直接展开为 `$sources`。
4. `-Dstdout.encoding=UTF-8` 未加引号被 PS 解析坏 → 加引号。
5. 实验内 `Path.of(KAFKA_HOME, "libs", "*")` 不接受 `*` → 改为字符串拼接。

## 局限

单机 3 进程，非真实网络分区/多机房；未测 unclean leader election、`acks=1/0` 丢数据对比、ISR 抖动、磁盘故障。
