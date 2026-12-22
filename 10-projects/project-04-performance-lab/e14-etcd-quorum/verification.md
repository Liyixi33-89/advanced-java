# 验证报告：E14 · 多节点 etcd 分区演练（quorum 语义）

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-22 |
| 状态 | PASS（资产；个人待评审） |
| 环境 | Windows 11 / amd64 / 16 CPU；Temurin OpenJDK 21.0.12.1；etcd v3.5.17（3 节点，单机 3 进程，client 22379/22381/22383，peer 32379/32381/32383） |
| 命令 | `powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e14-etcd-quorum.ps1` |
| 入口 | `lab.scheduler.EtcdPartitionDrill` |

## 原始输出

```text
E14 pids=9192,17568,42164
E14 nodes=3 healthy=3 members=3
E14 campaignWith3of3=2
E14 killedNode1=true healthyAfter=2 campaignWith2of3=4
E14 killedNode2=true healthyAfter=0 campaignWith1of3=0
E14 restored=true campaignAfterRestore=6
ASSERT threeHealthyAndMembers OK healthy=3 members=3
ASSERT campaignWithMajority OK token=2
ASSERT majorityAfterOneDown OK healthy=2 token=4
ASSERT minorityCannotWrite OK healthy=0 token=0
ASSERT quorumRestored OK restored=true token=6
RESULT PASS E14
```

## 结论

- 3/3 健康：成员 3、campaign 成功（fenceToken=2）；
- kill node1 后 2/3 仍可选举（token=4，fenceToken 单调递增）；
- 再 kill node2 后 1/3 失去 quorum：campaign 返回 0（写入/选举被拒）；
- 重启 node1、node2 后恢复 3/3，campaign 再次成功（token=6）。

## 过程中修复的问题

1. `peer` 端口算错（30379 应为 32379）→ 修正为 `32379 + (i-1)*2`。
2. etcd v3 HTTP 网关 `/v3/cluster/member/list` 只接受 POST → 改为 POST `{}`。
3. campaign 只请求 nodes[0]，node1 被杀后无法访问 → 改为依次尝试健康节点。
4. members 数组计数在首个 `}` 后提前 break → 修复为遍历完整数组。
5. PS5.1 需要 UTF-8 BOM（`replace_in_file` 写回丢 BOM 需重新补）。

## 局限

单机 3 进程，非真实网络分区；未测脑裂/双主、stale read、跨机房延迟。
