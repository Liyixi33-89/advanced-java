# E02～E12 验证报告：E12 · HTTP 微基准压测

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-18 |
| 状态 | PASS（资产；个人待评审） |
| 环境 | Windows 11 / amd64 / 16 CPU；Temurin OpenJDK 21.0.12.1；无第三方 Java 运行依赖（E10 用 Kafka 4.1.2 自带 libs） |
| 命令 | `powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e02-e12.ps1` |
| 入口 | `lab.load.LoadTestLab` |

## 预期

回环 HTTP 服务每请求 sleep 2ms，64 并发客户端、3000 请求：全部成功、P50 ≤ P95 ≤ P99、平均吞吐在单机千级 QPS；由于共用客户端线程池与协调，P99 会明显高于 P95。

## 原始输出

stdout:

```text
E12 requests=3000 success=3000 errors=0 errorRate=0.00% elapsedMs=1661 qps=1806.1 P50=12ms P95=21ms P99=1055ms
E12 environment=java:21.0.12.1 os:Windows 11/amd64 cpus=16 maxMemoryMB=16344
ASSERT loadCompletes OK success=3000 expected=3000
ASSERT latencyPercentilesOrdered OK P50=12 P95=21 P99=1055 qps=1806.140878988561
RESULT PASS E12
```

stderr: 空。

附加观测：`requests=3000 success=3000 errors=0 errorRate=0.00% elapsedMs=1661 qps=1806.1 P50=12ms P95=21ms P99=1055ms`；环境 `java:21.0.12.1 os:Windows 11/amd64 cpus=16 maxMemoryMB=16344`。

## 局限

本机回环、固定 2ms 处理、无数据库/网络；P99≈1000ms 说明客户端排队尾部，不代表服务端处理能力。不是容量评估，不可写成生产 QPS 或 SLA。
