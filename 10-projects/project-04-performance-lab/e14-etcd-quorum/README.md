# E14 · 多节点 etcd 分区演练（quorum 语义）

> 状态：**PASS**（本机 3 节点 etcd v3.5.17 机制实验，个人能力待评审）。

## 目标

验证 etcd 共识的 quorum 语义在真实 3 节点集群上的表现：

- 3/3 健康时可选举 Leader 并写入；
- kill 1 个节点（2/3 多数派）仍可选举与写入；
- 再 kill 1 个（1/3 少数派）失去 quorum，写入/选举失败；
- 恢复节点后 quorum 恢复。

## 运行方式

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e14-etcd-quorum.ps1
```

脚本自启 3 节点 etcd（client 22379/22381/22383，peer 32379/32381/32383，临时数据目录 `.session_tmps/etcd/quorum`），运行 `lab.scheduler.EtcdPartitionDrill` 后清理。
（依赖本机已有 etcd v3.5.17 二进制，不安装系统服务。）

## 断言

`threeHealthyAndMembers`（3/3 + members=3）、`campaignWithMajority`（3/3 选举成功 token>0）、`majorityAfterOneDown`（2/3 仍成功）、`minorityCannotWrite`（1/3 失败 token=0）、`quorumRestored`（重启后恢复）。

## 边界

- 单机 3 进程模拟 3 节点（共享磁盘/CPU/OS），**不是**真实网络分区（未用 iptables/网络隔离）。
- 未测：网络分区下的「双主/脑裂」场景、leader lease 失效瞬间的 stale read、跨机房延迟。
- 结果只证明 quorum 语义在本机可复现，不代表生产集群容量/可用性。
- 实际输出见 [verification.md](verification.md)。
