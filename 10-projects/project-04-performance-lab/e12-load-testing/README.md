# E12 · HTTP 微基准压测

> 状态：**PASS**（本机机制实验，个人能力待评审）。

## 预测（运行前）

回环 HTTP 服务每请求 sleep 2ms，64 并发客户端、3000 请求：全部成功、P50 ≤ P95 ≤ P99、平均吞吐在单机千级 QPS；由于共用客户端线程池与协调，P99 会明显高于 P95。

## 断言

loadCompletes: success == 3000 且 errors == 0, latencyPercentilesOrdered: P50 ≤ P95 ≤ P99 且 qps > 0。

## 运行方式

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e02-e12.ps1
```

或单独编译运行：

```powershell
javac -encoding UTF-8 --release 21 -proc:none -d <out> <src>
java -Dstdout.encoding=UTF-8 -cp <out> lab.load.LoadTestLab
```

统一验证脚本会在外部依赖缺失时把对应实验标为 BLOCKED，不伪造 PASS。

## 边界

- 这是单机/最小实验，不证明生产容量、可用性或个人能力等级。
- 个人掌握需按 [验收标准](../../../01-roadmap/assessment-standard.md) 提交证据并评审。
- 实际观测数据见 [verification.md](verification.md)。
