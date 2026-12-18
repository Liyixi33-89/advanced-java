# E02～E12 验证报告：E09 · Redis 缓存与 TTL

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-18 |
| 状态 | PASS（资产；个人待评审） |
| 环境 | Windows 11 / amd64 / 16 CPU；Temurin OpenJDK 21.0.12.1；无第三方 Java 运行依赖（E10 用 Kafka 4.1.2 自带 libs） |
| 命令 | `powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e02-e12.ps1` |
| 入口 | `lab.redis.RedisCacheLab` |

## 预期

本地 Redis 3.0.504：SET/DECR/GET 后库存为 99；负结果写入 `__NULL__` 并带 60s TTL；热点 key TTL 设为 2 后 TTL 返回 1～2。

## 原始输出

stdout:

```text
ASSERT hitAndAtomicDecrement OK stock=99
ASSERT negativeCache OK missing=__NULL__
ASSERT ttlSet OK ttl=2
RESULT PASS E09
```

stderr: 空。

## 局限

单实例本地 Redis，未做 Cluster/热点/穿透并发压测，未测缓存与 DB 一致性；使用的是本机已有 Redis 3.0.504，不是新版本。
