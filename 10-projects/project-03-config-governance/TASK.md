# 项目三 C-P0～C-P4 · 可执行任务清单

> 状态：**C-P1 有历史验证，C-P2 部分实现**。每项需附验证命令/证据，不能只勾选。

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
- [x] 长轮询接口（`DeferredResult` + `CompletableFuture`，含重查）
- [x] Redis Pub/Sub 跨实例广播唤醒（`RedisPubSub` 最小 RESP，Redis 不可达自动降级）
- [x] 客户端 SDK：本地快照原子写、启动兜底、md5 比较
- [x] 最小测试：隔离、版本不可变、Diff、回滚、长轮询生效/唤醒/超时、配置中心宕机可启动
- [ ] 长轮询连接释放和 Redis 断线后版本追赶验证

## C-P2（部分实现）

- [x] 灰度发布（ALL/RATIO/IP/TAG + 关闭回滚；`release_record` 落库）
- [x] 分批发布（`BatchReleaseService`：BATCH 分桶 + 推进/中止回滚）
- [x] 客户端实例上报与生效验证（`ClientInstanceService`）
- [x] 绑定 HTTP 认证身份与资源实际归属；覆盖读、写、发布、回滚和成员管理（本地回归见验证记录）
- [ ] 客户端认证联调及部署侧 TLS、账号运维验证
- [ ] 分批推进和中止的并发正确性；基于健康信号自动回滚
- [ ] 审计日志（before/after、只追加）

## C-P3（部分完成，见 [verification.md](verification.md)）

- [x] 长轮询并发压测（200 并发：线程数 6→8 不线性增长、唤醒延迟 247ms；进程内微基准）
- [x] 可观测性指标（`ConfigMetrics` + `GET /api/configs/metrics`：长轮询活跃/唤醒/超时、发布数、Redis 降级数）
- [x] Redis 宕机演练（`publish` 降级返回 false 不阻塞；本地长轮询仍唤醒）
- [x] HTTP 连接级压测（200 并发 pull 1467ms、100 并发长轮询 6082ms、线程 254→248；见 [HTTP_LOAD.md](HTTP_LOAD.md)）
- [x] 跨实例丢通知版本追赶（长轮询带 `version`，落后即立即返回 `catchUp=true` + 最新值；`ConfigCp3VersionCatchUpTest` 4 项）

## C-P4（未开始）

- [ ] 复盘与答辩（学习者证据）

## 明确不做

完整 Nacos 协议兼容、自研注册中心共识、完整 APM、K8s Operator。
