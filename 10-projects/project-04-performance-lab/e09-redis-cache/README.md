# E09 · Redis 缓存与 TTL

> 状态：**PASS**（本机机制实验，个人能力待评审）。

## 预测（运行前）

本地 Redis 3.0.504：SET/DECR/GET 后库存为 99；负结果写入空值标记（NEGATIVE_MARKER 字符串）并带 60s TTL；热点 key TTL 设为 2 后 TTL 返回 1～2。

## 断言

hitAndAtomicDecrement: stock == 99；negativeCache: missing == NEGATIVE_MARKER；ttlSet: ttl 在 1..2。

## 运行方式

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-e02-e12.ps1
```

或单独编译运行：

```powershell
javac -encoding UTF-8 --release 21 -proc:none -d <out> <src>
java -Dstdout.encoding=UTF-8 -cp <out> lab.redis.RedisCacheLab
```

统一验证脚本会在外部依赖缺失时把对应实验标为 BLOCKED，不伪造 PASS。

## 边界

- 这是单机/最小实验，不证明生产容量、可用性或个人能力等级。
- 个人掌握需按 [验收标准](../../../01-roadmap/assessment-standard.md) 提交证据并评审。
- 实际观测数据见 [verification.md](verification.md)。
