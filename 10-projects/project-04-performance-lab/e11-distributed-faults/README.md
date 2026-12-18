# E11 · 超时、重复与旧任期 Fencing

> 状态：**PASS**（本机机制实验，个人能力待评审）。

## 预测（运行前）

第一次扣款已执行但响应丢失，客户端用同一幂等键重试不会再扣款（余额 1000 → 900，去重表 1 条）；旧 Leader token=5 的写入被已见 token=10 的存储拒绝。

## 断言

idempotentRetry: balance == 900 且 dedupeSize == 1, fencingRejectsOldLeader: newWrite == true, oldWrite == false, value == new-leader-value。

## 运行方式

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e02-e12.ps1
```

或单独编译运行：

```powershell
javac -encoding UTF-8 --release 21 -proc:none -d <out> <src>
java -Dstdout.encoding=UTF-8 -cp <out> lab.fault.DistributedFaultLab
```

统一验证脚本会在外部依赖缺失时把对应实验标为 BLOCKED，不伪造 PASS。

## 边界

- 这是单机/最小实验，不证明生产容量、可用性或个人能力等级。
- 个人掌握需按 [验收标准](../../../01-roadmap/assessment-standard.md) 提交证据并评审。
- 实际观测数据见 [verification.md](verification.md)。
