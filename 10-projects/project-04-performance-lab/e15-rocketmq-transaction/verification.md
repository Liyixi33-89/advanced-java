# 验证报告：E15 · RocketMQ 事务消息

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-22 |
| 状态 | PASS（资产；个人待评审） |
| 环境 | Windows 11 / amd64 / 16 CPU；Temurin OpenJDK 21.0.12.1；RocketMQ 5.3.1（NameServer 9876 + Broker 10911，单机 ASYNC_MASTER，数据目录 `.session_tmps/rocketmq/store`） |
| 命令 | `powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e15-rocketmq.ps1` |
| 入口 | `lab.rocketmq.TransactionMessageLab` |

## 配置

`broker.conf`：`brokerRole=ASYNC_MASTER`、`flushDiskType=ASYNC_FLUSH`、`namesrvAddr=127.0.0.1:9876`、`autoCreateTopicEnable=true`、`transactionCheckInterval=3000`、`transactionTimeOut=4000`（缩短 UNKNOWN 回查等待）。
实验中通过 `DefaultMQAdminExt.createAndUpdateTopicConfig` 主动创建 4 队列 topic 并等待路由就绪。

## 原始输出

```text
E15 normalSend=true normalReceived=true commitSend=true commitReceived=true rollbackSend=true rollbackReceived=false checkCommitReceived=true checkCount=1 checkRollbackReceived=false checkRollbackCount=1
ASSERT normalSendOk OK status=SEND_OK
ASSERT normalReceived OK latch=true
ASSERT txCommitSendOk OK status=SEND_OK
ASSERT txCommitReceived OK latch=true
ASSERT txRollbackNotReceived OK received=false
ASSERT txCheckCommitReceived OK received=true checkCount=1
ASSERT txCheckRollbackNotReceived OK received=false checkCount=1
RESULT PASS E15
```

## 结论

- 普通消息正常投递与消费；
- 事务消息 COMMIT → 消费端收到；ROLLBACK → 消费端收不到（半消息不可见）；
- UNKNOWN → Broker 回查 `checkLocalTransaction` 被调用（checkCount=1）；回查确认 COMMIT → 收到，确认 ROLLBACK → 收不到。

## 过程中修复的问题

1. `Message` 构造器签名：5 参数 `(topic, tags, keys, body, Charset)` 不存在 → 改用 `(topic, tags, keys, byte[])`。
2. 消费状态枚举名：`CONSUME_OK` → `CONSUME_SUCCESS`。
3. 首次发送报 `No route info of this topic`（autoCreateTopic 依赖 Broker 定时注册）→ 用 `DefaultMQAdminExt.createAndUpdateTopicConfig` 主动建 topic + `examineTopicRouteInfo` 等路由。
4. `DefaultMQAdminExt` 无 `setTimeoutMillis`/`fetchTopicRouteInfo`/`TopicMessageType.getType` → 删除/改用 `examineTopicRouteInfo`。
5. 回查间隔默认 60s，测试等 10s 不够 → 实验等待 35s + broker `transactionCheckInterval=3000, transactionTimeOut=4000`。
6. 初始 NameServer/Broker 用旧数据目录残留 → 重启前清进程并复用干净配置。

## 局限

单机单 Broker，未验证主从/多副本/高可用/性能/堆积；与 Kafka 的对比仅基于 E13/E15 的语义实验，不是性能对比。
