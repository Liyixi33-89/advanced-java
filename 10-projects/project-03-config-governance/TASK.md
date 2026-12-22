# 项目三 C-P0 · 可执行任务清单

> 状态：**draft**（C-P0 基线已建，C-P1 未开始）。每项需附验证命令/证据，不能只勾选。

## C-P0（已完成）

- [x] PRD（[PRD.md](PRD.md)）
- [x] 架构（[ARCH.md](ARCH.md)）
- [x] DB（[DB.md](DB.md)）
- [x] API（[API.md](API.md)）
- [x] 复用 ADR-006 基线待 C-P1 评审；Redis 版本待选型

## C-P1（部分完成：真实 MySQL 已跑通，见 [verification.md](verification.md)）

- [x] 工程骨架 + 建表（app/draft_item/config_item/config_version/config_snapshot/audit_log 等）
- [x] 配置 CRUD + 环境/命名空间隔离
- [x] 版本发布 + 快照（不可变）+ Diff + 回滚（新建版本）
- [x] 长轮询接口（`CompletableFuture` 挂起 + double-check；未用 AsyncContext，见局限）
- [x] Redis Pub/Sub 跨实例广播唤醒（`RedisPubSub` 最小 RESP，Redis 不可达自动降级）
- [x] 客户端 SDK：本地快照原子写、启动兜底、md5 比较
- [x] 最小测试：隔离、版本不可变、Diff、回滚、长轮询生效/唤醒/超时、配置中心宕机可启动
- [x] 非阻塞长轮询（`DeferredResult` + 调度器超时）
- [x] 灰度发布（ALL/RATIO/IP/TAG + 关闭回滚；`release_record` 落库）
- [x] 分批发布（`BatchReleaseService`：BATCH 分桶 + 推进/中止回滚）
- [x] 客户端实例上报与生效验证（`ClientInstanceService`）
- [x] 最小多租户权限（`TenantGuard` + `tenant_member`，`config.tenant.enforce` 开关）
- [ ] 压测与可观测性指标（C-P3）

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
