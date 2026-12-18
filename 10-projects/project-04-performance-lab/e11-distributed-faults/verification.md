# E02～E12 验证报告：E11 · 超时、重复与旧任期 Fencing

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-18 |
| 状态 | PASS（资产；个人待评审） |
| 环境 | Windows 11 / amd64 / 16 CPU；Temurin OpenJDK 21.0.12.1；无第三方 Java 运行依赖（E10 用 Kafka 4.1.2 自带 libs） |
| 命令 | `powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e02-e12.ps1` |
| 入口 | `lab.fault.DistributedFaultLab` |

## 预期

第一次扣款已执行但响应丢失，客户端用同一幂等键重试不会再扣款（余额 1000 → 900，去重表 1 条）；旧 Leader token=5 的写入被已见 token=10 的存储拒绝。

## 原始输出

stdout:

```text
ASSERT idempotentRetry OK balance=900 expected=900 dedupeSize=1
ASSERT fencingRejectsOldLeader OK newWrite=true oldWrite=false value=new-leader-value
RESULT PASS E11
```

stderr: 空。

## 局限

单 JVM 内存模型，不含真实网络分区、时钟漂移或数据库事务；FencedStore 用 CAS 模拟存储端校验，未验证多节点场景。
