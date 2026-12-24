---
topic-id: mvcc-next-key-lock
stage: L-P2
status: experimentally-verified
target-level: L4
evidence: theory + experiment（E17/E18，MySQL 8.0.45）
env: MySQL 8.0.45（本机临时实例）；E17 MVCC/隔离级别、E18 死锁/锁等待
prerequisites:

  - ../../README.md
  - ../innodb-internals/innodb-storage-structure.md
updated: 2026-12-21
---

# MVCC、隔离级别与 Next-Key Lock

## 学习目标

能解释快照读与当前读的区别、RC/RR 下 MVCC 行为差异、Next-Key Lock 如何用间隙锁防止幻读，并能解释死锁成因。

## 前置检查

1. Read View 在 RC 和 RR 下分别何时创建？
2. 普通 `SELECT` 与 `SELECT ... FOR UPDATE` 分别读什么？
3. 什么是记录锁、间隙锁、临键锁？各自锁什么？
4. 为什么唯一索引等值查询通常只加记录锁？
5. 两个事务交叉更新如何产生死锁？如何降低死锁概率？

## 原理与架构

- **MVCC**：每行有隐藏 `trx_id`/`roll_ptr`，Undo Log 形成版本链；Read View 判断版本可见性。
  - RC：每条语句创建新 Read View；
  - RR：事务第一次快照读创建 Read View，后续复用（可重复读）。
- **快照读**：普通 SELECT，走 MVCC 不加锁；**当前读**：`SELECT ... FOR UPDATE`、`UPDATE`、`DELETE`，读取最新版本并加锁。
- **锁**：
  - 记录锁（Record Lock）：锁索引记录；
  - 间隙锁（Gap Lock）：锁索引区间，阻止插入；
  - Next-Key Lock = 记录锁 + 前面间隙；RR 默认用于防幻读。
  - 唯一索引等值命中时退化为记录锁；范围查询/非唯一索引会扩大锁范围。
- **死锁**：交叉加锁顺序不同；InnoDB 检测到死锁会回滚代价较小的事务；可通过统一加锁顺序、缩短事务、减少范围更新规避。

## 源码定位

本轮未核对 MySQL 源码；以官方文档和 `SHOW ENGINE INNODB STATUS` 分析为准。

## 最小实现

当前无 MVCC/锁实验。计划在临时 MySQL（E08 方式）做：RC/RR 重复读对比、间隙锁阻塞插入、交叉更新死锁复现。未做前不写实验结果。

## 业务场景

- 适用：订单/库存状态更新、分页查询、并发扣减。
- 不适用：长事务中保持大量当前读（锁范围扩大、阻塞）。
- 规模：热点行更新会串行化；分片/条件更新缓解。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 长事务 + RR | 锁持有久、Undo 膨胀 | 缩短事务，读已提交/降级 |
| 范围 UPDATE 无索引 | 锁大量记录/间隙 | 用索引条件、小批量 |
| 交叉更新 | 死锁 | 固定加锁顺序、重试 |
| 把快照读当当前读 | 读到旧值做决策 | 关键校验用 current read |

## 性能

未实测。锁等待与死锁是主要观测点；间隙锁会降低并发插入。

## 方案权衡

| 方案 | 一致性 | 并发 | 适用 |
|---|---|---|---|
| RR + Next-Key | 防幻读 | 较低 | 默认 |
| RC | 读已提交 | 较高 | 多数互联网业务评估 |
| 条件更新原子 SQL | 强 | 高 | 库存扣减（E08 同类思路） |

## 项目映射

- [交易项目](../../../10-projects/project-01-trading-platform/README.md) 库存扣减用条件更新 + 短事务；订单状态更新按主键 CAS。

## 验收

- 资产：draft（理论）+ E17 MVCC/隔离级别实验（PASS）+ E18 死锁/锁等待实验（PASS）。
- 个人：能用两个会话复现 RR 快照读与间隙锁，并解释死锁日志。

## 演进与复盘

E17 已在真实 MySQL 8.0.45 验证：RC 事务内可见他人提交、RR 快照稳定、RR 下 UPDATE/FOR UPDATE 为当前读、RR 普通读不出现幻读（`FOR UPDATE` 当前读可见新行）、长事务在 `innodb_trx` 可见。
E18 已在真实 MySQL 8.0.45 验证：相同加锁顺序无死锁、相反顺序触发 1213 死锁、`innodb_lock_wait_timeout=1` 返回 1205、唯一键冲突为等待非死锁、`SHOW ENGINE INNODB STATUS` 记录 `LATEST DETECTED DEADLOCK`。
证据见 [E17](../../../10-projects/project-04-performance-lab/e17-mysql-mvcc/verification.md) 与 [E18](../../../10-projects/project-04-performance-lab/e18-mysql-deadlock/verification.md)。

遗留：未测间隙锁/临键锁的具体锁范围与 RC 下的间隙锁差异；未做高并发死锁率统计。
