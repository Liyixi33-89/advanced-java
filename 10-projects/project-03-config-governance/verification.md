# 项目三 C-P0/C-P1 验证报告

> 状态：**C-P1/C-P2 部分能力有历史验证**（真实 MySQL 8.0.45）；不代表当前提交回归、阶段 Gate 完成或生产可用性。个人能力待评审。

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
- `ConfigEventBus`：本地通知与 Redis Pub/Sub；断线后可靠追赶仍待端到端验证。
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
- **历史成员检查原型（已替换）** `TenantGuard`：当时 `config.tenant.enforce` 默认关闭；开启时只检查分批写请求中的 `operator`，不等于认证。当前行为见下文回归。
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

## 当前回归：HTTP 认证与租户授权（2026-12-23）

- `mvn -o -B -f 10-projects/project-03-config-governance/pom.xml verify`：**PASS，30 项，0 失败、0 错误、0 跳过**（JDK 21、独立 loopback MySQL 8.0.45、本机 Redis）；`dc94e9b` 的 [GitHub Actions Java 检查](https://github.com/Liyixi33-89/advanced-java/actions/runs/51283520381) 同样通过 30 项。该提交的 [安全检查](https://github.com/Liyixi33-89/advanced-java/actions/runs/51283520257) 拦截了测试中的固定口令字面量；改由运行时生成后，原安全扫描和 2 项 `ConfigSecurityHttpTest` 本地通过，远端尚未重跑。
- `ConfigSecurityHttpTest` 使用真实 Basic、BCrypt 和 CSRF 过滤器；验证匿名和错误凭据被拒、缺 CSRF 被拒、CSRF 会话不能代替认证、旧 `operator` 不决定当前身份。该测试不依赖数据库。
- `ConfigHttpTest` / `ConfigCp2Test` 验证真实 MySQL 中的成员授权、操作人记录、读写权限、数字 `appId` 的归属、跨租户拒绝和非 `BATCH` 记录不受分批接口修改；被拒后的发布状态不变。
- 首次全量运行暴露发布通知早于数据库提交：监听线程可能唤醒却读到旧配置。发布和回滚通知已移到提交之后，重跑全量通过；不代表跨实例丢通知可恢复。
- [交易客户端只读联调](../project-01-trading-platform/verification.md)已用实际配置中心进程和隔离 MySQL 验证 `VIEWER` 成功拉取、错误凭据和跨租户拒绝；不覆盖生产 TLS 或客户端写入。

## C-P3 可观测性 + 压测 + 故障演练（2026-12-24）

- **可观测性** `ConfigMetrics` + `GET /api/configs/metrics`：`longpoll.started/woke/timeout`、`activeLongPolls`、`publish.count`、`redis.publish_failed`、`longpoll.active`。长轮询开始/唤醒/超时/活跃计数接入 `LongPollingService`；`ConfigEventBus.publish` 统计发布次数与 Redis 不可达降级次数。
- **长轮询压测** `ConfigCp3StressTest`（进程内微基准，非生产容量结论）：
  - 200 个并发长轮询：订阅 207ms、一次发布后全部唤醒、唤醒延迟 247ms、**线程数 6→8（+2，不随连接数线性增长）**；
  - 负载下 3 次发布：`publish.count` +3、每个 listener 恰好唤醒一次、活跃计数归零。
- **故障演练** `ConfigCp3FaultDrillTest`：Redis 不可达 `publish` 返回 false 且不抛异常/不阻塞（<3s）；Redis 未启用时本地长轮询仍被唤醒、不计 `redis.publish_failed`；发布计数正常累加；禁用 Redis 的实例可正常创建与运行（配置中心无 Redis 可用）。
- 修复：`LongPollingService.listenAsync` double-check 命中时提前返回完成态 future，避免再调度超时任务（否则会多计一次超时）。

## C-P3 测试结果（2026-12-24）

```text
Tests run: 6,  Failures: 0, Errors: 0, Skipped: 0 -- ConfigCp2Test
Tests run: 4,  Failures: 0, Errors: 0, Skipped: 0 -- ConfigCp3FaultDrillTest
Tests run: 4,  Failures: 0, Errors: 0, Skipped: 0 -- ConfigCp3MetricsTest
Tests run: 2,  Failures: 0, Errors: 0, Skipped: 0 -- ConfigCp3StressTest
Tests run: 7,  Failures: 0, Errors: 0, Skipped: 0 -- ConfigHttpTest
Tests run: 2,  Failures: 0, Errors: 0, Skipped: 0 -- ConfigSecurityHttpTest
Tests run: 11, Failures: 0, Errors: 0, Skipped: 0 -- ConfigServiceTest
Tests run: 4,  Failures: 0, Errors: 0, Skipped: 0 -- GrayAndRedisTest
Tests run: 40, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

## C-P3 HTTP 连接级压测（2026-12-25，真实服务器）

见 [HTTP_LOAD.md](HTTP_LOAD.md)。脚本 `tools/e25-config-http-load.ps1` 启动真实配置中心（18081）+ 临时 MySQL（13306）：

| 指标 | 实测 |
|---|---|
| 200 并发 `GET /api/configs/pull` | 200/200 成功，1467ms |
| 100 并发 `POST /api/configs/listener`（长轮询 waitMs=3000，独立 session + CSRF） | 100/100 成功，6082ms |
| 服务线程数 | 254 → 248（挂起不占业务线程） |
| 认证 | Basic + CSRF 每请求轮换（save 后 publish 必须重取 token） |

结论：真实 HTTP 层下并发读取与长轮询均正常，长轮询挂起不随并发新增线程。

## C-P3 版本追赶（丢通知后收敛，2026-12-25）

- `ConfigService.latestVersionOf(appId)`：暴露当前生效版本号。
- `LongPollingService.listenAsync(appId, clientMd5, waitMs, clientVersion)`：**带 version 的长轮询**——
  - 客户端 version 落后于当前生效版本（模拟跨实例 Pub/Sub 丢通知、客户端重启）→ **立即返回**最新生效配置：`changedKeys` + `values`/`md5`/`version` + `catchUp=true`，不再挂起等事件；
  - version 一致 → 与原先一致（挂起等事件/超时）；
  - `version=null` → 旧行为（兼容）。
- `ListenRequest` 增加可选字段 `version`；`POST /api/configs/listener` 透传；指标新增 `longpoll.catch_up`。
- 新增 `ConfigCp3VersionCatchUpTest` 4 项：落后 version 立即追赶（不等 5s，elapsed<1.5s）、客户端带旧 md5/version 在丢通知后收敛到 v2、version 一致不追赶并等事件、null version 保持旧行为。

## E27 指标接 Micrometer + Prometheus（2026-12-25）

- `pom.xml` 增加 `spring-boot-starter-actuator` + `io.micrometer:micrometer-registry-prometheus`（BOM 1.12.5）。
- `application.yml` 暴露 `prometheus` 端点（`health,info,metrics,prometheus`）+ 通用标签 `application=config-governance`。
- `ConfigMetrics` 桥接 Micrometer：`inc/add` → `Counter`（`.` 保留，Micrometer 导出时转 `_total`）；`config.longpoll.active` Gauge；内存计数与 `/api/configs/metrics` 保留不变。
- `ConfigSecurity` 显式放行：`/actuator/health` 匿名、`/actuator/prometheus` **需认证**（`anyRequest().denyAll()` 仍然拦截其它路径）。
- 新增 `ConfigPrometheusEndpointTest`（`@AutoConfigureObservability`）：断言 JVM 指标、`application` 标签、`longpoll_catch_up_total`、`config_longpoll_active`、`hikaricp_connections`。
- 配置全量 45 项（新增 1 项）。
- 关键：Spring Boot 3 测试默认禁用 observability 导出（`management.defaults.metrics.export.enabled=false`）→ 必须 `@AutoConfigureObservability`，否则 `/actuator/prometheus` 404。

## 局限（未做）

- 有 Redis Pub/Sub 与 `DeferredResult` HTTP 长轮询；未验证跨实例丢通知后版本追赶、断线清理（HTTP 压测为无变更超时返回，未测发布唤醒的 HTTP 级表现）。
- 有灰度、分批及手动中止，未验证并发推进与基于健康信号的自动回滚。
- HTTP 身份与资源归属已验证；审计全面覆盖、只追加约束和生产身份服务仍待完成。
- 有客户端上报及版本分布，离线与滞后判定仍待验证。
- 指标为内存计数（`/api/configs/metrics`），未接 Micrometer/Prometheus；HTTP 压测为单机微基准，非容量结论。
