# E02～E12 验证报告：E10 · Kafka 消费积压与分区并行

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-18 |
| 状态 | PASS（资产；个人待评审） |
| 环境 | Windows 11 / amd64 / 16 CPU；Temurin OpenJDK 21.0.12.1；无第三方 Java 运行依赖（E10 用 Kafka 4.1.2 自带 libs） |
| 命令 | `powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e02-e12.ps1` |
| 入口 | `lab.kafka.KafkaBacklogLab` |

## 预期

3 分区 topic 写 300 条消息；单消费者每条 sleep 30ms 约 9～11s；3 消费者（对应 3 分区）约 3～4s。

## 原始输出

stdout:

```text
E10 topic=lab-e10-backlog-1797578425079 partitions=3
E10 messages=300 partitions=3 produceMs=262 singleConsumerMs=11027 singleConsumed=300 multiConsumerMs=4168 multiConsumed=300
ASSERT topicPartitions OK partitions=3
ASSERT singleConsumerProcessedAll OK processed=300
ASSERT multiConsumerProcessedAll OK processed=300
ASSERT partitionParallelismSpeedsUp OK singleMs=11027 multiMs=4168
RESULT PASS E10
```

stderr: 空。

附加观测：Kafka 4.1.2 单节点 KRaft（临时目录、1 副本、3 分区），`produceMs=262`，`singleConsumerMs=11027`，`multiConsumerMs=4168`；未调用 deleteTopics（规避 Windows LogDirFailure）。

## 局限

单节点 KRaft 集群（Kafka 4.1.2，临时目录，1 副本），不是生产多副本集群；未测 ISR 抖动、rebalance、事务与磁盘容量。Windows 下删除 topic 触发 LogDirFailure，脚本已不再删除 topic（留待临时日志目录清理）。
