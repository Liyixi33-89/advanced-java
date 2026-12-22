# E15 · RocketMQ 事务消息（半消息、回查、回滚）

> 状态：**PASS**（本机真实 NameServer/Broker 机制实验，个人能力待评审）。不是生产集群/性能验证。

## 目标

在 RocketMQ 5.3.1（NameServer 9876 + Broker 10911）上验证事务消息语义：

- 普通消息：`produce → push consumer` 正常收到；
- 事务消息 **COMMIT**：`sendMessageInTransaction` 返回 SEND_OK → 消费端收到；
- 事务消息 **ROLLBACK**：半消息回滚 → 消费端**收不到**（半消息对消费者不可见）；
- 事务消息 **UNKNOWN → Broker 回查 → COMMIT**：`checkLocalTransaction` 被调用（checkCount≥1）→ 消费端收到；
- 事务消息 **UNKNOWN → Broker 回查 → ROLLBACK**：`checkLocalTransaction` 被调用（checkCount≥1）→ 消费端收不到。

## 运行方式

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e15-rocketmq.ps1
```

脚本自动启动 NameServer（9876）与 Broker（10911，配置在 `.session_tmps/rocketmq/conf/broker.conf`，数据目录 `.session_tmps/rocketmq/store`），运行后清理进程。
依赖本机 m2 的 `org.apache.rocketmq:*:5.3.1`（已存在于 `~/.m2/repository`），不安装系统服务。

## 断言

`normalSendOk`、`normalReceived`、`txCommitSendOk`、`txCommitReceived`、`txRollbackNotReceived`、`txCheckCommitReceived`（checkCount≥1）、`txCheckRollbackNotReceived`（checkCount≥1）。

## 对比结论（与 Kafka 4.1.2 / ADR-008）

| 维度 | RocketMQ 5.3.1（E15 实测） | Kafka 4.1.2（ADR-008 / E13 实测） |
|---|---|---|
| 事务消息 | 原生内置（半消息 + 回查 `checkLocalTransaction`），已实测 | 无「消息事务 + 本地事务回查」内置模型；用 Outbox 表 + 幂等消费替代（ADR-004/008） |
| 消息可见性 | 半消息对消费者不可见，COMMIT 后才可见 | 无半消息；Outbox 未投递前仅存 DB |
| 回查 | 支持 UNKNOWN → Broker 定时回查（实测 `checkCount=1`） | 无内置回查；靠 Outbox 重试/死信 |
| 运维 | NameServer + Broker（需 9876/10911） | KRaft 单节点即可（9092） |
| 分区/副本 | 队列 + 主从（E15 用单机 ASYNC_MASTER，未验副本） | 分区 + ISR（E13 验证 rf=3 宕机/恢复） |

**边界**：E15 只验证「事务消息语义」；RocketMQ 的副本/高可用/性能未验证。生产选型见 [ADR-008](../../../decisions/ADR-008-message-broker-selection.md)。

## 边界

- 单机单 Broker（ASYNC_MASTER），**不是**主从/多副本集群；未测 broker 宕机。
- 未测事务消息的性能/吞吐、消息堆积、重试与死信。
- 结果只证明事务消息语义在本机可复现，不代表生产可用性。
- 实际输出见 [verification.md](verification.md)。
