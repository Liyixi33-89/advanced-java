---
topic-id: nio-io-models
stage: L-P1
status: draft
target-level: L4
evidence: theory + source-verified
env: Temurin OpenJDK 21.0.12.1 / Windows 11（Linux epoll 差异另注）
prerequisites:

  - ../../01-roadmap/phase-plan.md
  - ../class-loading/class-loading-mechanism.md
updated: 2026-12-24
---

# Java IO 模型：BIO/NIO/AIO 与零拷贝

## 学习目标

能区分 BIO（阻塞 IO）、NIO（同步非阻塞 + 多路复用）、AIO（异步 IO）的线程模型与适用场景；能解释 `Selector`/`epoll` 的工作方式、`Channel`/`Buffer` 与流式 IO 的差异、以及零拷贝（`sendfile`/`mmap`/`DirectBuffer`）的收益与代价。

## 前置检查

1. 阻塞 IO 为什么「一连接一线程」？线程数到 1 万时会发生什么？
2. NIO 的 `Selector` 如何用一个线程管理多个连接？`select`/`poll`/`epoll` 的差异是什么？
3. AIO 在 Linux 上为什么不如 NIO 流行？JDK 的 `AsynchronousChannelGroup` 依赖什么？
4. `DirectByteBuffer` 与堆内 `ByteBuffer` 的区别？为什么 DirectBuffer 适合密集 IO？
5. 零拷贝的三种实现（`sendfile`、`mmap`、`splice`）分别减少了哪几次数据拷贝？

## 原理与架构

- **BIO**：`InputStream/OutputStream` + 每连接一个线程；阻塞在 `read()` 上；连接数增长线性消耗线程（线程栈 1MB 量级），受限于线程数与上下文切换。
- **NIO**：`Channel` + `Buffer` + `Selector`；`Selector.select()` 阻塞等待就绪事件（`OP_ACCEPT`/`OP_READ`/`OP_WRITE`）；一个线程轮询多个 Channel，事件驱动分发。JDK 7+ 在 Linux 上默认使用 `epoll`（`sun.nio.ch.EPollSelectorImpl`）。
- **AIO**：`AsynchronousSocketChannel` + completion handler；Linux 上 JDK 用 epoll 模拟（并非真正 `io_uring`），实际价值受限。
- **epoll 要点**：内核红黑树存放 fd、就绪链表记录事件；`epoll_ctl` 注册、`epoll_wait` 等待；相比 `select` 每次拷贝全量 fd 集合、有 FD 上限（1024）的问题。
- **Buffer**：`position`/`limit`/`capacity`、`flip`/`compact`；堆内缓冲区由 GC 管理，DirectBuffer 在堆外（`-XX:MaxDirectMemorySize`）。
- **零拷贝**：`FileChannel.transferTo` 在 Linux 走 `sendfile`（不需要用户态参与）；`mmap` 把文件映射到内存；`DirectBuffer` 减少一次堆内→堆外的拷贝。普通 read+write 需要 4 次上下文切换、2-3 次数据拷贝。

```mermaid
flowchart LR
  A[BIO: 1 conn -> 1 thread] --> B[阻塞 read]
  C[NIO: Selector 单线程轮询] --> D[就绪事件 -> Worker 处理]
  E[AIO: 完成回调] --> F[系统依赖强]
```

## 源码定位

| 版本 | 类 / 方法 | 源码路径 | 核对状态 |
|---|---|---|---|
| JDK 21.0.12.1 | `Selector#select`、`EPollSelectorImpl` | `java.base/sun/nio/ch/EPollSelectorImpl.java` | 资料索引 |
| JDK 21.0.12.1 | `FileChannel#transferTo` | `java.base/java/nio/channels/FileChannel.java` | 资料索引 |
| JDK 21.0.12.1 | `ByteBuffer` / `DirectByteBuffer` | `java.base/java/nio/ByteBuffer.java` | 资料索引 |
| JDK 21.0.12.1 | `AsynchronousChannelGroup` | `java.base/java/nio/channels/AsynchronousChannelGroup.java` | 资料索引 |

> Linux 的 `epoll` 与 Windows `select`/`AFD` 实现不同，跨平台行为不可照搬。

## 最小实现

- 代码位置：暂无独立实验；计划在性能实验室新增「Echo Server 三模型对比」：BIO（每连接线程）vs NIO（Selector）vs 虚拟线程阻塞（JDK 21），对比连接数 1000 时的线程数与吞吐。
- 示意（伪代码）：

  ```text
  BIO : ServerSocket.accept() -> new Thread(handle(socket)).start()
  NIO : ServerSocketChannel.register(selector, OP_ACCEPT)
        loop { selector.select(); for (key : selectedKeys) handle(key) }
  ```

## 业务场景

- 适用：BIO 适合连接数少（几十）的业务；NIO/Netty 适合高连接数（万级）网关、推送、IM；零拷贝适合文件传输、日志/消息存储。
- 不适用：AIO 在 Linux 上不推荐；小文件/低并发场景 NIO 的复杂度不划算。
- 规模假设：示例（连接数 1 万、每连接 1 线程需 1 万线程），非实测。

## 故障与边界

| 异常 | 触发条件 | 系统表现 | 恢复/规避 |
|---|---|---|---|
| 线程暴涨 | BIO 每连接一线程 | CPU 上下文切换、OOM | 线程池 + 限流；改 NIO |
| FD 耗尽 | 连接数 > `ulimit -n` | `Too many open files` | 提升 fd 限制、检查泄漏 |
| DirectBuffer OOM | 堆外内存超限 | `OutOfMemoryError: Direct buffer memory` | 限制 `MaxDirectMemorySize`、及时释放 |
| Selector 空轮询 | epoll bug（JDK 已知） | CPU 100% | 升级 JDK、设置超时 |
| 半包/粘包 | TCP 流式无消息边界 | 解析错乱 | 长度字段/分隔符协议 |

## 性能

- 关注指标：线程数、上下文切换（`vmstat`）、吞吐、连接数上限、DirectBuffer 占用。
- 实测数据：未测；计划通过 Echo Server 对比线程数与吞吐。
- 成本与容量边界：NIO 单线程可管理数万连接，但业务处理仍需 Worker 池。

## 方案权衡

| 方案 | 收益 | 代价/复杂度 | 运维与成本 | 适用边界 |
|---|---|---|---|---|
| BIO（本文） | 编程简单 | 线程随连接线性增长 | 低 | 低并发 |
| NIO/Netty | 高连接数、低线程占用 | 编程复杂、调试难 | 中 | 网关、IM、推送 |
| 虚拟线程 + BIO（JDK 21） | 写法简单 + 高并发 | 需注意 pinning、连接池 | 中 | 新项目高并发 |
| 零拷贝 | 减少拷贝与 CPU | 仅限特定场景 | 低 | 文件传输、日志 |

## 项目映射

- 三个项目均为 HTTP/数据库型业务，未直接写 Netty；但连接池（HikariCP）、Redis/Kafka 客户端、Tomcat 的 NIO 都依赖这些机制。
- 计划实验：性能实验室新增 Echo Server 对比（未实现）。

## 验收

- 机器：暂无（计划脚本 + 断言）。
- 个人：能画出 BIO/NIO/AIO 线程模型、解释 epoll 与 select 差异、说出零拷贝减少的拷贝次数。
- 判定人：学习者 + 评审。

## 演进与复盘

- 规模增长后的瓶颈：BIO 线程数、FD 上限、DirectBuffer。
- 迁移与回退路径：BIO → NIO/Netty；或 JDK 21 虚拟线程。
- 技术债与下一步：补充 Echo Server 实验。
