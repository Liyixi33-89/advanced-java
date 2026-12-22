# 项目一 T-P0 · 复盘记录

> 状态：**draft**。尚未有实现/压测/故障数据，以下为待验证清单，不是已完成复盘。

## 当前阶段复盘（T-P0/T-P1）

### 已完成

- T-P0：PRD/ARCH/DB/API/TASK/TEST/BENCHMARK/DEPLOY/RETRO 草案；ADR-004（proposed）、ADR-005（accepted）、ADR-006（accepted，版本已填）。
- T-P1：Spring Boot 3.2.5 + JDBC + MySQL 8 最小实现落地，真实 MySQL 8.0.45 上 11 项 JUnit 测试通过（并发扣减、下单幂等、重复回调、金额校验、状态机、取消释放库存、游标分页）。
- 修复：游标分页多取一条（size+1 用于判断下一页）后未截断导致返回 11 条，已截断并重跑通过。

### 遇到的问题

- 依赖离线构建需要确认 Maven 本地缓存；已核对 Spring Boot 3.2.5 / Spring 6.1.6 / JUnit 5.10.2 / MySQL Connector 8.3.0 / Hikari 5.0.1 均存在。
- 临时 MySQL 需独立 datadir/端口避免碰系统服务（E08 思路复用）。

### 下一步（按依赖）

1. T-P2：Outbox 投递器 + 重试 + 死信、消费端幂等、预占超时释放任务、对账脚本、故障注入。
2. ADR-004 在 T-P2 验证后转 accepted。
3. T-P3：压测（含硬件/负载/吞吐/P99/拒绝率）、限流/熔断、可观测性。

### 技术债（待还）

- Outbox 仅写入无投递；未实现 Flyway（当前 Spring SQL init）；无压测；无部署演练。

## 后续复盘模板（T-P1..T-P4 使用）

记录：日期、现象/触发、观测数据、根因、修复、改进项、同类问题排查、是否更新 ADR。

## 关联

[TASK.md](TASK.md)、[00-governance/quality-gates.md](../../00-governance/quality-gates.md)、[00-governance/learning-workflow.md](../../00-governance/learning-workflow.md)。
