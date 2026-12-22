# 项目三 C-P0 · 可执行任务清单

> 状态：**draft**（C-P0 基线已建，C-P1 未开始）。每项需附验证命令/证据，不能只勾选。

## C-P0（已完成）

- [x] PRD（[PRD.md](PRD.md)）
- [x] 架构（[ARCH.md](ARCH.md)）
- [x] DB（[DB.md](DB.md)）
- [x] API（[API.md](API.md)）
- [x] 复用 ADR-006 基线待 C-P1 评审；Redis 版本待选型

## C-P1（未开始）

- [ ] 工程骨架 + 建表（app/config_item/config_version/config_snapshot/audit_log）
- [ ] 配置 CRUD + 环境/命名空间隔离
- [ ] 版本发布 + 快照（不可变）+ Diff + 回滚（新建版本）
- [ ] 长轮询接口（`AsyncContext` 不占线程）+ 挂起请求注册表 + double-check
- [ ] Redis Pub/Sub 跨实例广播唤醒
- [ ] 客户端 SDK：本地快照原子写、启动兜底、长轮询循环
- [ ] 最小测试：隔离、版本不可变、Diff、回滚、长轮询生效、配置中心宕机可启动

## C-P2（未开始）

- [ ] 灰度发布（IP/TAG/RATIO 稳定哈希）+ 分批
- [ ] 生效验证（client_instance.current_version）+ 自动回滚
- [ ] 审计日志（before/after、只追加）
- [ ] 最小多租户隔离（API + SQL 双重）

## C-P3（未开始）

- [ ] 压测：长轮询并发连接数/线程数、配置读取 QPS
- [ ] 可观测性指标
- [ ] 故障演练（配置中心宕机、Redis 宕机）

## C-P4（未开始）

- [ ] 复盘与答辩（学习者证据）

## 明确不做

完整 Nacos 协议兼容、自研注册中心共识、完整 APM、K8s Operator。
