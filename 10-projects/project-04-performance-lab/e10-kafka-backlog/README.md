# E10 · Kafka 消费积压与分区并行

> 状态：**PASS**（本机机制实验，个人能力待评审）。

## 预测（运行前）

3 分区 topic 写 300 条消息；单消费者每条 sleep 30ms 约 9～11s；3 消费者（对应 3 分区）约 3～4s。

## 断言

topicPartitions == 3, singleConsumerProcessedAll & multiConsumerProcessedAll == 300, partitionParallelismSpeedsUp: multiMs < singleMs。

## 运行方式

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e02-e12.ps1
```

或单独编译运行：

```powershell
javac -encoding UTF-8 --release 21 -proc:none -d <out> <src>
java -Dstdout.encoding=UTF-8 -cp <out> lab.kafka.KafkaBacklogLab
```

统一验证脚本会在外部依赖缺失时把对应实验标为 BLOCKED，不伪造 PASS。

## 边界

- 这是单机/最小实验，不证明生产容量、可用性或个人能力等级。
- 个人掌握需按 [验收标准](../../../01-roadmap/assessment-standard.md) 提交证据并评审。
- 实际观测数据见 [verification.md](verification.md)。
