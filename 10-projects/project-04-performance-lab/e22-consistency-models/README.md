# E22 · 分布式一致性模型验证（读己之写 / 单调读 / 线性一致）

> 状态：**PASS**（真实 MySQL 8.0.45 三库模拟主+两副本 + 真实 etcd v3.5.17；个人能力待评审）。

## 目标

用「显式版本水位」确定性复现异步复制延迟（不依赖时间竞态），验证三种一致性模型的实际表现：

| 断言 | 行为 |
|---|---|
| `asyncReplicaStale` | 主库写 v1，副本水位未到 → 副本读到 `null`，主库读到 v1（异步副本不保证强一致） |
| `readYourWrites` | 客户端写 v2 后立刻读副本 → 读到旧值 v1（**违反读己之写**）；改读主库 → v2（修复） |
| `monotonicReads` | 客户端已在副本1看到 v2，再读落后副本2 → 回到 v1（**违反单调读**）；粘性路由到副本1 → 始终 v2（修复） |
| `etcdLinearizable` | etcd（Raft）写入后立即读同一节点 → 必见新值（线性一致读） |

## 运行方式

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e22-consistency-models.ps1
```

依赖临时 MySQL（13306）与 etcd（2379）；任一不可达时 `BLOCKED` 退出 2。

## 结论

- **异步复制天然不保证读己之写/单调读**：主库写成功后副本可能还没同步；客户端直连副本（负载均衡随机路由）就会读到旧值或「时间倒流」。
- **修复手段**：
  - 读己之写 → 写后短时间内读主库（或按用户粘性路由）；或写等待副本 ACK；
  - 单调读 → 同一客户端粘性到同一副本（按 user/session 哈希），保证不回退；
  - 线性一致读 → 走共识协议（etcd/Raft 的默认读）或单主读。
- etcd 的默认读是线性一致的（走 Raft leader），所以写入后立即读必见新值；跨节点读也可能被 leader 协调。

## 边界

- 副本延迟用「显式版本水位」模拟，不是真实网络延迟/主从复制延迟。
- 未验证 etcd 的 `Serializable`（线性一致）与 `SerializableSnapshot`（本地读，可能旧值）差异；未做多节点 etcd 跨节点读。
- 未验证因果一致（causal）与「读己之写」在 KV 存储的实现差异。
- 结果只证明语义在本机可复现，不代表生产可用性。

实际输出见 [verification.md](verification.md)。
