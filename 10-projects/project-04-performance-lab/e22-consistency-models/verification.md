# 验证报告：E22 · 分布式一致性模型验证

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-24 |
| 状态 | PASS（资产；个人待评审） |
| 环境 | Windows 11 / amd64；Temurin OpenJDK 21.0.12.1；MySQL 8.0.45（13306，三库 e22_primary / e22_replica1 / e22_replica2）；etcd v3.5.17（2379）；mysql-connector-j 8.3.0；Jackson 2.15.4 |
| 命令 | `powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e22-consistency-models.ps1` |
| 入口 | `lab.consistency.ConsistencyModelsLab` |

## 断言结果（原始输出）

```text
ASSERT asyncReplicaStale OK replica=null primary=v1
ASSERT readYourWrites OK replicaRead=v1 primaryRead=v2
ASSERT monotonicReads OK first=v2 lagging=v1 sticky=v2
ASSERT etcdLinearizable OK written=v-1939137064177300 read=v-1939137064177300
RESULT PASS E22
E22 exit=0
```

## 结论

- 异步副本水位未同步时读到 `null`（主库已是 v1）——异步复制不保证强一致；
- 写 v2 后立即读副本得到旧值 v1（违反读己之写），读主库得到 v2（修复路径有效）；
- 先在副本1见 v2，再从落后副本2读到 v1（违反单调读），粘性路由到副本1则始终 v2；
- etcd 写入后立即读同一节点必见新值（线性一致读）。

## 局限

副本延迟用版本水位模拟，非真实复制；未验证 etcd 本地读（可能旧值）、跨节点读、因果一致。
