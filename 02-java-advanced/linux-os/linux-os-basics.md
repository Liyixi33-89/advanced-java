---
topic-id: linux-os-basics
stage: L-P1
status: draft
target-level: L4
evidence: theory
env: Linux 6.x 视角（WSL/容器同构）；Windows 差异另注
prerequisites:

  - ../../01-roadmap/phase-plan.md
  - ../network-tcp/tcp-http-troubleshooting.md
updated: 2026-12-24
---

# Linux 与操作系统基础：进程/内存/IO/容器

## 学习目标

能解释进程与线程（`clone` 共享地址空间）、上下文切换、虚拟内存与 Page Cache、文件描述符、cgroup 资源限制，能读懂 `top`/`vmstat`/`iostat`/`free`/`ps` 的核心列，并能把「CPU 高 / 内存涨 / IO 慢 / 容器被 OOMKilled」映射到系统层指标。

## 前置检查

1. 进程与线程在 Linux 上的区别？（`clone` 的共享标志）
2. 上下文切换为什么慢？`vmstat` 的 `cs` 高说明什么？
3. Page Cache 是什么？为什么 `free` 显示内存快满了但系统正常？
4. 文件描述符（FD）上限与 Java 的 `Too many open files` 是什么关系？
5. 容器的 `memory limit` 与 JVM 堆内存是什么关系？为什么会 `OOMKilled`？

## 原理与架构

- **进程/线程**：Linux 用 `task_struct` 描述调度实体，`clone()` 通过共享标志决定是否共享地址空间/文件描述符；线程 = 共享地址空间的轻量进程；上下文切换 = 保存/恢复寄存器与页表（切换进程还要切页表/CR3）。
- **调度**：CFS（完全公平调度）按 vruntime 分配 CPU；`load average` 是运行队列长度（可运行 + 不可中断睡眠）的指数平均。
- **内存**：虚拟地址空间 → 页表 → 物理页；缺页中断从磁盘/Page Cache 加载；`free` 的 `available` 才是可用内存（`buff/cache` 可回收）；swap 在内存压力下换出匿名页。
- **Page Cache 与 IO**：文件读写先经过 Page Cache；`buff/cache` 高通常是好事；`dirty` 页回写产生 IO 抖动；`iostat` 的 `%iowait`、`await`、`util` 反映磁盘饱和度。
- **FD**：每个 socket/文件占一个 FD，默认上限 `ulimit -n`（如 1024/65535）；连接池/大并发易触顶 → `Too many open files`。
- **cgroup**：容器通过 cgroup 限制 CPU（`cpu.max`）与内存（`memory.max`）；内存达到 limit 触发 OOM Killer（`OOMKilled`，exit 137）。
- **JVM 与容器**：JDK 10+ 默认 `UseContainerSupport`，`-XX:MaxRAMPercentage` 按容器 limit 计算堆上限；容器内堆 + 堆外（Metaspace/Direct/线程栈）之和需小于 limit，否则会被 OOMKilled。

```mermaid
flowchart LR
  A[Java 进程] --> B[线程 / 栈]
  A --> C[堆 / 堆外]
  A --> D[FD / Socket]
  C --> E[cgroup 内存限制 -> OOMKilled]
  D --> F[ulimit -n -> Too many open files]
  B --> G[CFS 调度 -> load / cs]
```

## 源码定位

| 版本 | 机制 | 位置 | 核对状态 |
|---|---|---|---|
| Linux 6.x | CFS 调度、cgroup v2 | `kernel/sched/fair.c`、`kernel/cgroup/` | 资料索引 |
| JDK 21.0.12.1 | 容器资源感知 | `jdk.internal.platform.CgroupSubsystem` | 资料索引 |
| Linux 6.x | 页缓存/回写 | `mm/page-writeback.c` | 资料索引 |

> 内核版本间参数默认值会变化，以目标发行版实测为准。

## 最小实现

- 代码位置：暂无独立实验；计划在容器中运行 Java 进程，用 `docker run --memory=256m` 观察 `OOMKilled` 与 JVM `MaxRAMPercentage` 行为。
- 示意（伪代码）：

  ```text
  docker run --memory=256m java -XX:MaxRAMPercentage=75 -jar app.jar
  # 观察 docker inspect 的 OOMKilled 与 dmesg 的 oom-kill 日志
  ```

## 业务场景

- 适用：所有后端服务的部署与排障；容器化部署（K8s）必须理解 cgroup 限制与 JVM 参数。
- 不适用：本地开发机无容器场景可简化。
- 规模假设：示例，非实测。

## 故障与边界

| 现象 | 触发条件 | 系统表现 | 恢复/规避 |
|---|---|---|---|
| `OOMKilled`（exit 137） | 容器内存超 limit | 进程被内核杀 | 调大 limit 或降堆/堆外；`MaxRAMPercentage` |
| `load` 高但 CPU 空闲 | 大量不可中断睡眠（IO/锁） | 请求变慢 | 查 `iowait`/磁盘/网络 |
| CPU 高 | 死循环/GC 线程 | 响应慢 | `top -H` + 线程栈（Arthas/jstack） |
| FD 耗尽 | 连接泄漏、并发连接多 | `Too many open files` | `ulimit -n`、查泄漏 |
| Page Cache 满 | 大量文件读写 | `free` 显示缓存高 | 正常现象；关注 `dirty` |
| swap 抖动 | 内存不足且启用 swap | 性能骤降 | 关闭 swap 或加内存 |
| 端口耗尽 | 短连接 `TIME_WAIT` 多 | 无法建连 | 连接复用、调内核参数 |

## 性能

- 关注指标：`load`、`%us/%sy/%wa`、`cs`（上下文切换）、`available`、`%iowait`、`await`。
- 实测数据：未测；E04 CPU 热点/E05 内存泄漏用 JVM 工具定位，未做系统层观测。
- 成本与容量边界：容器 limit 决定内存/CPU 上限，需与 JVM 参数联动。

## 方案权衡

| 方案 | 收益 | 代价/复杂度 | 运维与成本 | 适用边界 |
|---|---|---|---|---|
| 容器 + cgroup 限制（本文） | 隔离、可配额 | 需理解 limit 与 JVM 关系 | 中 | K8s/容器平台 |
| 虚拟机 | 隔离强 | 资源开销大 | 高 | 强隔离需求 |
| 物理机直跑 | 性能最好 | 隔离差 | 低 | 单租户 |

## 项目映射

- 交易/调度/配置三个项目在 CI（GitHub Actions ubuntu-latest）与 Docker MySQL 上运行；`java-build.yml` 的服务容器即 cgroup 实践环境。
- 交易项目曾遇 `Too many connections`（MySQL 连接上限），属于系统资源上限类问题的同构案例。

## 验收

- 机器：暂无（计划脚本断言容器 OOMKilled 行为）。
- 个人：能解释 `load`/`iowait`/`available`、说出 `OOMKilled` 与堆 OOM 的区别、能读 `vmstat`/`iostat`。
- 判定人：学习者 + 评审。

## 演进与复盘

- 规模增长后的瓶颈：内存 limit、CPU quota、FD 上限、磁盘 IO。
- 迁移与回退路径：调大 limit / 调整 JVM 参数 / 扩实例。
- 技术债与下一步：补充容器资源限制实验。
