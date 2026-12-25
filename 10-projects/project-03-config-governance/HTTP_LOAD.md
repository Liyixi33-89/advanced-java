# 配置中心 HTTP 连接级压测（E25 / C-P3 尾项）

> 状态：**PASS**（真实启动配置中心 18081 + 临时 MySQL 13306；本机单机微基准，非生产容量结论）。

## 目的

补上 C-P3「HTTP 连接级压测」：在**真实 HTTP 服务器**上验证 DeferredResult 长轮询与配置读取的并发行为（此前的 `ConfigCp3StressTest` 是进程内 Java API 压测，不经过 HTTP/连接/线程池）。

## 方法

脚本 `tools/e25-config-http-load.ps1`：

1. 随机密码 + BCrypt 哈希（`tools/e25-gen-hash.ps1`，走 `SPRING_APPLICATION_JSON` 注入 `config.auth.users.alice`）
2. 启动 `config-governance` jar（18081，`SQL_INIT_MODE=always` 自动建表；`config.long-poll.default-wait-ms=3000`）
3. 用 Basic 认证 + CSRF（Spring Security 6 **每次请求后轮换 token**，POST 前必须重新取 `/api/configs/csrf`）完成 save + publish
4. 并发请求：
   - **200 个并发 `GET /api/configs/pull`**（配置读取）
   - **100 个并发 `POST /api/configs/listener`**（长轮询，每客户端独立 session + CSRF，`waitMs=3000`）
5. 观测：成功数、总耗时、JVM 线程数前后变化

## 结果（2026-12-25 实测）

```text
E25 pull requests=200 ok=200 elapsedMs=1467
E25 longpoll requests=100 ok=100 elapsedMs=6082 (waitMs=3000)
E25 app threads before=254 after=248
RESULT PASS E25
```

| 指标 | 实测 | 说明 |
|---|---|---|
| 200 并发配置读取 | 200/200 成功，1467ms | 单机 MySQL，平均 ~7ms/请求（含 Hikari 连接） |
| 100 并发长轮询 | 100/100 成功，6082ms | 全部按 waitMs=3000 挂起后超时返回（无变更）；总耗时 6s 含连接建立与 CSRF 获取 |
| 服务线程数 | 254 → 248 | 长轮询挂起**不新增业务线程**（DeferredResult 释放请求线程） |
| 认证 | Basic + CSRF（每请求轮换） | 验证 `ConfigSecurity` 在真实 HTTP 下工作 |

## 结论

- 配置中心在真实 HTTP 层下，200 读取 / 100 长轮询并发全部成功，长轮询挂起不占线程（线程数不随并发增长）；
- 长轮询挂起时长受 `waitMs` 控制（默认上限 `default-wait-ms`），适合大量客户端等待变更；
- Spring Security 6 的 CSRF token 每次请求轮换，客户端每次 POST 都要重新取（真实客户端 SDK 需注意）。

## 边界

- 单机（客户端与服务器同机）、无独立压测机、无预热；**不是生产容量结论**。
- 长轮询全部为「无变更超时返回」，未测「发布唤醒全部挂起连接」的 HTTP 级表现（进程内 `ConfigCp3StressTest` 覆盖了唤醒）。
- 未测认证失败/限流/连接队列溢出。
- 未测真实多实例 + Redis Pub/Sub 跨实例唤醒。

## 环境与命令

```powershell
# 先启动临时 MySQL 13306，再：
powershell -NoProfile -ExecutionPolicy Bypass -File tools/e25-config-http-load.ps1
```
