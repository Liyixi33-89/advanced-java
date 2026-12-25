# 验证报告：E24 · 调度真实网络分区演练（iptables + 3 节点 etcd）

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-25 |
| 状态 | PASS（资产；个人待评审） |
| 环境 | Windows 11 + WSL2 Ubuntu（内核 6.6.87.2-microsoft-standard-WSL2，root）；etcd v3.5.17（3 节点，端口 22379/22381/22383，peer 32379/32381/32383）；iptables v1.8.10；JDK 21 |
| 命令 | `powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e24-etcd-network-partition.ps1` |
| 入口 | `lab.scheduler.EtcdNetworkPartitionDrill` |

## 断言结果（原始输出）

```text
E24 nodes=3 healthy=3 members=3
ASSERT threeHealthyAndMembers OK healthy=3 members=3
ASSERT campaignOnNode1 OK tokenA=2
E24 partition node1 (iptables DROP)
ASSERT node1UnreachableByNetwork OK node1Healthy=false healthyAfter=2
ASSERT isolatedNodeCannotCampaign OK tokenIsolated=0
ASSERT majorityReelectsAfterLeaseExpiry OK tokenA=2 tokenB=4
ASSERT minorityNodeCannotCampaign OK healthyAfter=0 tokenMinority=0
ASSERT quorumRestored OK restored=true tokenRestored=6
RESULT PASS E24
E24 exit=0
```

## 结论

- 3 节点 etcd 正常；通过 node1 可竞选 Leader（tokenA=2）；
- iptables 阻断 node1 后：node1 不可达（健康检查失败）、node2/node3 健康 → 被隔离节点无法竞选（token=0）；
- 租约（TTL 3s）到期后多数派 node2 重新竞选成功（tokenB=4 > tokenA=2）；
- 再隔离 node2 后为 1/3 少数派 → 竞选失败（token=0）；注意此时 etcd 的 /health 对整个集群都报不健康（`healthyAfter=0`）；
- 解除 iptables → 恢复 3/3 → 再次竞选成功（token=6）。

## 过程中修复的问题

1. PowerShell here-string 生成 WSL 脚本时丢了换行 → 改为独立 `tools/e24-run-wsl.sh`（纯 ASCII）；
2. Windows 路径转 WSL 路径：`C:` → `/mnt/c`（注意大小写）；
3. `minorityNodeCannotCampaign` 断言原期望 `healthy==1`，实际无 quorum 时 etcd /health 全员不健康 → 改为 `<= 1`；
4. `quorumRestored` 失败：前一轮 Leader 的 key 仍由旧租约持有 → 每轮竞选后 `deleterange` resign，再重新竞选。

## 局限

单机 WSL2 3 进程 + iptables DROP（非跨主机网络/非丢包抖动）；未验证 etcd 本地读；调度 Java 进程未直接参与（演练直接操作 etcd HTTP）。
