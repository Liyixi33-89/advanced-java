# E24 · 调度真实网络分区演练（iptables + 3 节点 etcd）

> 状态：**PASS**（WSL2 Ubuntu + iptables + 3 节点 etcd v3.5.17；个人能力待评审）。

## 与 E14 的区别

| 实验 | 模拟方式 | 节点进程 |
|---|---|---|
| E14 | kill 节点进程（进程死掉） | 被杀掉 |
| **E24** | **iptables 阻断端口（网络分区）** | **进程仍活着，只是网络不可达** |

E24 更接近真实的「网络分区」：被隔离的节点仍能运行、仍会尝试写，但它的请求无法到达多数派。

## 断言（7 条全部 PASS）

| 断言 | 行为 |
|---|---|
| `threeHealthyAndMembers` | 3 节点健康、members=3 |
| `campaignOnNode1` | 通过 node1 竞选 Leader（租约 TTL=3s）→ tokenA=2 |
| `node1UnreachableByNetwork` | iptables DROP node1 的 client(22379)/peer(32379) 后，node1 健康检查失败，node2/node3 仍健康 |
| `isolatedNodeCannotCampaign` | 被隔离的 node1 上竞选失败（token=0）——无法联系多数派 |
| `majorityReelectsAfterLeaseExpiry` | 租约到期（node1 无法续约）后，多数派 node2 重新竞选成功（tokenB=4 > tokenA=2） |
| `minorityNodeCannotCampaign` | 再隔离 node2 后（剩 node3，1/3 少数派）→ 竞选失败（token=0） |
| `quorumRestored` | 解除 iptables → 恢复 3/3 → 再次竞选成功（token=6） |

## 运行方式

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e24-etcd-network-partition.ps1
```

脚本在 **WSL2 Ubuntu（root）** 内执行：启动 3 节点 etcd（22379/22381/22383，peer 32379/32381/32383）→ 运行 Java 演练 → 用 iptables 阻断/解除 → `trap` 清理 iptables 与 etcd 进程。
依赖 WSL2 Ubuntu、iptables、`/opt/e24/etcd-v3.5.17-linux-amd64/etcd`（不在则自动下载）与 WSL 内 JDK 21。

## 结论

- **网络分区 ≠ 进程宕机**：被隔离节点仍存活、仍会发请求，但无法获得多数派确认 → 写/竞选失败（etcd 需 quorum）。
- **租约是分区的安全阀**：分区后 Leader 无法续约，租约 TTL 到期后旧 Leader 失去领导权；多数派重新选举产生更大的 `fenceToken`（mod_revision 单调递增），旧 Leader 的写入被存储侧 fencing 拒绝。
- **无 quorum 时 etcd 连 /health 都报不健康**（节点自身不再是可用成员）——观测上要注意，不能只看 /health。
- 调度 `LeaderLeaseKeeper` + `CronScheduler` 的 `holdsLease()` 检查正是为此设计：租约失效 → 停调度。

## 边界

- 单机 WSL2 内 3 个 etcd 进程 + iptables 模拟分区（不是跨主机网络）；Windows 侧未参与分区。
- 未验证 etcd 跨节点读 / 本地读（SerializableSnapshot）差异；未验证真实网络丢包/抖动（iptables DROP 是全部拦截）。
- 未接入调度项目真实 Java 进程（演练直接操作 etcd HTTP），与调度测试互补。
- 结果只证明机制可复现，不代表生产可用性。

实际输出见 [verification.md](verification.md)。
