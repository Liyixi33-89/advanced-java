---
topic-id: tcp-http-troubleshooting
stage: L-P1
status: draft
target-level: L4
evidence: theory + source-verified
env: Temurin OpenJDK 21.0.12.1 / Windows 11 / Linux 差异另注
prerequisites:

  - ../../01-roadmap/phase-plan.md
  - ../java-io/nio-io-models.md
updated: 2026-12-24
---

# TCP/HTTP 与网络故障排查

## 学习目标

能解释 TCP 三次握手/四次挥手与状态机（`TIME_WAIT` / `CLOSE_WAIT`）、HTTP/1.1 Keep-Alive 与连接复用、连接队列（`somaxconn` / `backlog`）溢出、DNS 解析与缓存，并能用 `ss`/`netstat`/`tcpdump` 定位「连接超时 / 连接拒绝 / 偶发重置 / 连接泄漏」类故障。

## 前置检查

1. 三次握手与四次挥手分别交换了什么？为什么需要 `TIME_WAIT`？
2. `CLOSE_WAIT` 堆积说明什么？（提示：本端没有 close）
3. `netstat` 里 `LISTEN`、`ESTABLISHED`、`TIME_WAIT`、`CLOSE_WAIT` 各自含义？
4. HTTP Keep-Alive 与 TCP KeepAlive 是一回事吗？
5. `connect timeout` 与 `connection refused` 分别对应什么根因？

## 原理与架构

- **三次握手**：`SYN` → `SYN+ACK` → `ACK`；客户端 `connect()` 阻塞到握手完成或超时（connect timeout）。
- **四次挥手**：主动方 `FIN` → 对端 `ACK` → 对端 `FIN` → 主动方 `ACK`；主动方进入 `TIME_WAIT`（2MSL）等待，保证最后的 `ACK` 能重传、旧连接报文不串扰新连接。
- **`CLOSE_WAIT`**：被动方收到 `FIN` 回 `ACK` 后等待本端应用 `close()`；大量 `CLOSE_WAIT` = 应用没关闭连接（连接泄漏/未关闭的 Socket）。
- **连接队列**：`listen(fd, backlog)` 的 backlog 与内核 `somaxconn` 取小值；全连接队列（accept queue）满时新连接可能被丢弃/拒绝（`SYN` 重传、`connection timed out`）。
- **HTTP/1.1 Keep-Alive**：同一条 TCP 连接上串行发送多个请求（管线化几乎不用）；`Connection: close` 关闭；连接池（Apache HttpClient / OkHttp / JDK HttpClient）复用连接。TCP KeepAlive 是内核探测对端是否存活（默认 2 小时），与 HTTP Keep-Alive 无关。
- **DNS**：`InetAddress`/`getaddrinfo` 解析 → 本地缓存（JVM `networkaddress.cache.ttl`、OS）→ 递归 DNS；解析失败/超时会导致 `UnknownHostException` 或首次请求慢。
- **常见故障映射**：`connection refused`（端口没监听/防火墙 REJECT）、`connect timed out`（网络不通/防火墙 DROP/握手丢包）、`connection reset`（对端异常关闭/RST）、`read timeout`（对端处理慢或半开连接）、`Too many open files`（FD 耗尽）。

```mermaid
sequenceDiagram
  participant C as Client
  participant S as Server
  C->>S: SYN
  S->>C: SYN+ACK
  C->>S: ACK
  Note over C,S: ESTABLISHED
  C->>S: FIN
  S->>C: ACK (CLOSE_WAIT)
  S->>C: FIN (LAST_ACK)
  C->>S: ACK (TIME_WAIT)
```

## 源码定位

| 版本 | 类 / 方法 | 源码路径 | 核对状态 |
|---|---|---|---|
| JDK 21.0.12.1 | `Socket#connect` / `SocketInputStream` | `java.base/java/net/Socket.java` | 资料索引 |
| JDK 21.0.12.1 | `InetAddress` 缓存策略 | `networkaddress.cache.ttl`（`java.security`） | 资料索引 |
| JDK 21.0.12.1 | `HttpClient`（JDK 11+） | `java.net.http` | 资料索引 |
| Linux 内核 | `tcp_tw_reuse`、`somaxconn` | `/proc/sys/net/ipv4/`、`/proc/sys/net/core/` | 资料索引 |

> 内核参数为 Linux 视角；Windows 行为不同（如 `TIME_WAIT` 默认 120s、`dynamicport` 耗尽）。

## 最小实现

- 代码位置：暂无独立实验；计划新增「连接状态观测」实验：用 `Socket` + `ServerSocket` 构造服务端，用 `ss -tan` / `netstat -ano` 观察 `ESTABLISHED`、`TIME_WAIT`、`CLOSE_WAIT`，并模拟 backlog 1 + 并发 connect 观察拒绝。
- 示意（伪代码）：

  ```text
  server = ServerSocket(port, backlog=1)
  client connect -> accept 后不 close -> 观察 CLOSE_WAIT 堆积
  ```

## 业务场景

- 适用：所有 RPC/HTTP/消息客户端；连接池配置（最大连接数、空闲超时、Keep-Alive）与网关、LB 参数都依赖这些知识。
- 不适用：不涉及网络的本地计算模块。
- 规模假设：示例，非实测。

## 故障与边界

| 异常 | 触发条件 | 系统表现 | 恢复/规避 |
|---|---|---|---|
| `connection refused` | 端口未监听/防火墙 REJECT | 立即失败 | 检查监听端口与安全组 |
| `connect timeout` | 网络不通/防火墙 DROP | 卡到超时 | 网络排查、`tcpdump` |
| `CLOSE_WAIT` 堆积 | 应用未 close 连接 | FD 耗尽 | 检查连接关闭逻辑、try-with-resources |
| `TIME_WAIT` 过多 | 短连接高频开关 | 端口耗尽 | 连接复用、`tcp_tw_reuse` |
| 半开连接 | 对端宕机无 FIN | `read` 永久阻塞 | 设置 `read timeout`、TCP KeepAlive |
| DNS 解析慢/失败 | DNS 不可达、缓存未命中 | 首次请求慢/`UnknownHostException` | 本地缓存、重试、`hosts` 兜底 |
| `Too many open files` | FD 超 `ulimit -n` | 建连失败 | 提升 FD 限制、查泄漏 |

## 性能

- 关注指标：连接建立耗时、`TIME_WAIT`/`CLOSE_WAIT` 数量、连接复用率、DNS 解析耗时。
- 实测数据：未测；计划用 `ss -s` 统计连接状态分布。
- 成本与容量边界：`TIME_WAIT` 占用本地端口（约 2.8 万可用端口），高频短连接需复用。

## 方案权衡

| 方案 | 收益 | 代价/复杂度 | 运维与成本 | 适用边界 |
|---|---|---|---|---|
| HTTP Keep-Alive + 连接池（本文） | 复用连接、降低握手成本 | 需配空闲超时/最大连接 | 低 | 服务间调用 |
| 短连接 | 简单 | 握手成本高、`TIME_WAIT` 多 | 中 | 低频调用 |
| HTTP/2 多路复用 | 单连接并行 | 服务端支持要求 | 中 | 浏览器/网关 |
| 自定义长连接协议（RPC） | 性能最好 | 复杂度高 | 高 | 内部 RPC |

## 项目映射

- 交易/调度/配置三个项目均通过 HTTP（JDK `HttpClient`、Spring MVC）与数据库/Linux Socket 交互；E16 的 `ConfigCenterDegradeClient` 配了 3s 超时即为网络故障防护示例。
- 计划实验：网络连接状态观测（未实现）。

## 验收

- 机器：暂无（计划脚本断言连接状态）。
- 个人：能画出三次握手/四次挥手、解释 `CLOSE_WAIT` 堆积根因、说出 `connect timeout` 与 `connection refused` 的区别。
- 判定人：学习者 + 评审。

## 演进与复盘

- 规模增长后的瓶颈：连接数、端口耗尽、DNS 压力。
- 迁移与回退路径：短连接 → 连接池。
- 技术债与下一步：补充 `ss`/`tcpdump` 观测实验。
