# 项目三 C-P0/C-P1 验证报告

> 状态：**C-P1 资产 PASS**（真实 MySQL 8.0.45 测试通过）；个人能力待评审。不代表生产可用性验证。

## 环境

| 项 | 值 |
|---|---|
| JDK | Temurin 21.0.12.1 |
| Maven | 3.9.14 |
| Spring Boot | 3.2.5 |
| MySQL | 8.0.45（临时实例 127.0.0.1:13306，库 `config_test`） |

## 运行命令

```powershell
mvn -o -B -f 10-projects/project-03-config-governance/pom.xml test
```

## C-P1 实现覆盖

- `ConfigService`：`saveDraft`（草稿表 `draft_item`，不生效）→ `publish`（写生效表 `config_item` + 不可变快照 `config_snapshot` + 版本单调递增）→ `versions`/`diff`（added/removed/changed）→ `rollback`（以历史快照创建新版本，历史版本不可变）→ `pull`（全量+md5）→ `changedKeys`（md5 比较）→ `audit`（只追加 `audit_log`）。
- `LongPollingService`：按 `appId` 订阅 `ConfigEventBus`，挂起 `CompletableFuture`；发布后立即唤醒；注册监听前后各查一次变更（double-check 防丢失）；超时返回空 `changedKeys`。
- `ConfigEventBus`：单实例内存事件总线；多实例可替换为 Redis Pub/Sub（未实现真实 Redis 广播）。
- `ClientSnapshot`：拉取远端 → 原子写本地快照（tmp + move）；远端不可用时刷新失败不覆盖快照；新实例 `loadSnapshot()` 从本地快照启动。
- 环境/命名空间隔离：所有查询按 `app_id`（tenant+env+appName+namespace），不同 env 的 app_id 不同，天然隔离。
- Controller：`POST /api/configs`、`POST /api/configs/publish`、`GET /api/configs/versions`、`GET /api/configs/diff`、`POST /api/configs/rollback`、`POST /api/configs/listener`、`GET /api/configs/pull`。
- schema：`app`、`draft_item`、`config_item`、`config_version`、`config_snapshot`、`release_record`、`client_instance`、`audit_log`。

## 实际结果

```text
Tests run: 4,  Failures: 0, Errors: 0, Skipped: 0 -- dev.growth.config.ConfigHttpTest
Tests run: 11, Failures: 0, Errors: 0, Skipped: 0 -- dev.growth.config.ConfigServiceTest
Tests run: 4,  Failures: 0, Errors: 0, Skipped: 0 -- dev.growth.config.GrayAndRedisTest
Tests run: 19, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

覆盖点：环境隔离（prod 不可见 dev 配置）、草稿不生效、发布生成版本、diff（added/changed/from→to）、回滚新建版本且历史可追溯、无草稿发布拒绝（2002）、审计记录、长轮询立即返回/唤醒/超时、客户端快照原子写与启动兜底、远端失败不覆盖快照、HTTP 层保存/发布/拉取/版本/diff/未知应用 404、灰度 RATIO 稳定哈希（1000 个 clientId 命中 150~250 区间）、灰度 IP/TAG/ALL 命中与关闭回落到最新生效版本、Redis Pub/Sub 真实收发（本机 Redis 3.0.504，Redis 不可达时 publish 返回 false 降级）。

## 本轮新增（2026-12-22 第二轮）

- **DeferredResult 非阻塞长轮询**：`ConfigController.listener` 改为返回 `DeferredResult`，`LongPollingService.listenAsync` 用事件监听 + 调度器超时完成 Future，Servlet 线程立即释放；MockMvc 测试改用 asyncDispatch。
- **Redis Pub/Sub 跨实例广播**：`RedisPubSub`（JDK Socket 实现最小 RESP，不引入客户端依赖）：`publish` 短连接 PUBLISH、`subscribe` 守护线程阻塞读取订阅消息；`ConfigEventBus` 改为本地通知 + Redis 广播，Redis 不可达自动降级仅本地。
- **灰度发布** `GrayReleaseService`：`release_record` 落库；目标类型 ALL/RATIO（稳定哈希）/IP/TAG；`pull` 带 `clientId/ip` 时优先命中灰度版本快照；`closeGray` 标记 AUTO_ROLLBACK 回到最新生效版本；`POST /api/configs/gray`、`/gray/close`、`GET /gray/releases`。
- **缺陷修复**：`ConfigController` 缺 `LinkedHashMap` 导入；`RetryService` 领取重试 SQL 参数个数不匹配（同轮调度项目）。

## 过程中发现并修正

- 测试断言修正：`saveDraft` 会先建 app，未发布时 `pull` 返回空 `values` 而非 404（正确行为），修正断言。
- 设计调整：草稿与生效分离（新增 `draft_item` 表），避免「保存即生效」。

## C-P2 新增（2026-12-22）

- **分批发布** `BatchReleaseService`：`target_type=BATCH`，`target_value=released/total`；客户端按 `clientId` 稳定分桶，`bucket < released` 才命中目标版本；`advanceBatch` 推进、`abortBatch` 标 FAILED 并自动关闭回滚；接口 `POST /api/configs/batch`、`/{releaseId}/advance`、`/{releaseId}/abort`、`GET /batch/releases`。`pull` 优先按灰度（IP/TAG/RATIO）→ 分批命中。
- **客户端实例上报与生效验证** `ClientInstanceService`：`POST /api/configs/clients/report`、`GET /api/configs/clients/verify?targetVersion=`（版本分布/滞后客户端/是否全部生效）、`GET /api/configs/clients`。
- **最小多租户权限** `TenantGuard`：`tenant_member(tenant, operator, role)`，`config.tenant.enforce`（默认 false 兼容既有测试）打开后写操作要求 OWNER/ADMIN（ADMIN 可跨租户），未授权返回 2003；`POST/GET /api/configs/tenants/members`。
- schema 增加 `tenant_member` 表。

## C-P2 测试结果

```text
Tests run: 6,  Failures: 0, Errors: 0, Skipped: 0 -- ConfigCp2Test（分桶稳定/分批推进/中止回滚/目标版本校验/客户端上报与生效/租户权限）
Tests run: 4,  Failures: 0, Errors: 0, Skipped: 0 -- ConfigHttpTest
Tests run: 11, Failures: 0, Errors: 0, Skipped: 0 -- ConfigServiceTest
Tests run: 4,  Failures: 0, Errors: 0, Skipped: 0 -- GrayAndRedisTest
Tests run: 25, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

## 局限（未做）

- 跨实例广播未用真实 Redis（`ConfigEventBus` 为内存实现）；`release_record` 灰度/分批发布与自动回滚未实现。
- 长轮询为 `CompletableFuture.get` 阻塞当前请求线程（未用 Servlet `AsyncContext`），高并发长连接会占线程——已在代码注释与文档标注。
- 审计只追加未做防篡改哈希链；多租户仅逻辑隔离（按 tenant 字段）未做权限校验。
- 无指标/压测；`client_instance` 上报未实现。
