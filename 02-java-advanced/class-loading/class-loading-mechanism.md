---
topic-id: class-loading-mechanism
stage: L-P1
status: draft
target-level: L4
evidence: theory + source-verified
env: Temurin OpenJDK 21.0.12.1 / Windows 11
prerequisites:

  - ../../01-roadmap/phase-plan.md
  - ../jvm/jfr-g1-zgc-tuning.md
updated: 2026-12-24
---

# 类加载机制与双亲委派

## 学习目标

能解释类加载的三个阶段（加载 / 链接 / 初始化）、双亲委派模型的委派顺序与破坏场景、类加载器与类唯一性的关系（同名类不同加载器不相等），并能诊断 `ClassNotFoundException` / `NoClassDefFoundError` / `LinkageError` / `Metaspace OOM`。

## 前置检查

1. 类加载的几个阶段分别做什么？`<clinit>` 在哪个阶段执行？
2. 双亲委派为什么要「先委派父加载器」？举一个破坏它的场景（如 Tomcat / SPI / OSGi）。
3. 为什么「同一个类被两个类加载器加载后，`instanceof` 不成立」？
4. `Class.forName` 与 `ClassLoader.loadClass` 的区别是什么？
5. 什么情况下会发生类卸载？为什么自定义类加载器容易导致 Metaspace 泄漏？

## 原理与架构

- **三个阶段**：加载（读取字节码、生成 `Class` 对象）→ 链接（验证 → 准备（静态变量赋默认值）→ 解析（符号引用转直接引用））→ 初始化（执行 `<clinit>`，首次主动使用触发）。
- **双亲委派**：`loadClass` 先 `findLoadedClass` 检查已加载 → 委派父加载器 → 父加载器失败才自己 `findClass`。`ClassLoader.loadClass` 的模板方法在 JDK 21 的 `java.base/java/lang/ClassLoader.java`。
- **加载器层次**：Bootstrap（`<JAVA_HOME>/lib`，C++ 实现）→ Platform → Application（`classpath`）→ 自定义。
- **类唯一性**：JVM 以「类加载器实例 + 类的全限定名」标识一个类；不同加载器加载的同名类互不兼容（`instanceof` 为 false）。
- **委派被破坏的场景**：SPI（`Thread.currentThread().getContextClassLoader()`）、Tomcat（Webapp 优先、父子隔离）、OSGi（网状委派）、热部署（每次新建类加载器）。
- **初始化触发条件**：`new`、访问静态字段（非编译期常量）、调用静态方法、反射、初始化子类、`main` 类。

```mermaid
flowchart TD
  A[loadClass 请求] --> B{findLoadedClass 已加载?}
  B -->|是| C[返回]
  B -->|否| D{父加载器存在?}
  D -->|是| E[委派父加载器]
  E -->|成功| C
  E -->|失败| F[findClass 自己加载]
  D -->|否| F
  F -->|成功| C
  F -->|失败| G[ClassNotFoundException]
```

## 源码定位

| 版本 | 类 / 方法 | 源码路径 | 核对状态 |
|---|---|---|---|
| JDK 21.0.12.1 | `ClassLoader#loadClass(String, boolean)` | `java.base/java/lang/ClassLoader.java` | 资料索引（入口方法）；未逐行核对整个委派链 |
| JDK 21.0.12.1 | `ClassLoader#findClass(String)` | `java.base/java/lang/ClassLoader.java` | 资料索引 |
| JDK 21.0.12.1 | 类加载时机（`<clinit>`） | JVM 规范 §5.5 初始化 | 规范索引 |

> 不跨 JDK 版本照搬内部实现；JDK 9 起扩展类加载器更名为 Platform ClassLoader。

## 最小实现

- 代码位置：暂无独立实验；计划在性能实验室新增实验（自定义 `ClassLoader` + 同名类隔离 + 类卸载与 Metaspace 引用）。
- 示意代码（伪代码，不可直接运行）：

  ```text
  class MyLoader extends ClassLoader:
      findClass(name) -> 读取自定义目录字节码 -> defineClass(name, bytes, 0, len)
  loader1 = new MyLoader("dir1"); loader2 = new MyLoader("dir2")
  Class<?> c1 = loader1.loadClass("SameName"); Class<?> c2 = loader2.loadClass("SameName")
  assert c1 != c2 && !c1.isInstance(c2.newInstance())
  ```

## 业务场景

- 适用：框架/插件化（Tomcat、OSGi、SPI 扩展）、热部署、多版本依赖隔离、字节码增强（Agent）。
- 不适用：普通业务代码无需自定义类加载器；滥用会导致类唯一性混乱与 Metaspace 泄漏。
- 规模假设：示例，非实测。

## 故障与边界

| 异常 | 触发条件 | 系统表现 | 恢复/规避 |
|---|---|---|---|
| `ClassNotFoundException` | `loadClass` 找不到类 | 启动/调用失败 | 检查 classpath、加载器层次、委派 |
| `NoClassDefFoundError` | 编译有、运行时缺或初始化失败 | 首次使用时报错 | 检查依赖与 `<clinit>` 异常 |
| `LinkageError` | 类加载器冲突 / 版本不一致 | 同包类冲突 | 统一加载器、排除冲突依赖 |
| `Metaspace OOM` | 大量类加载器不释放、类只增不减 | 堆外内存上涨 | 避免频繁新建加载器，监控 NMT |
| 类卸载失败 | 静态引用持有类加载器 | 无法回收 | 热部署后释放引用，避免静态缓存 |

## 性能

- 关注指标：类加载耗时、Metaspace 使用量、Full GC 频率（元空间回收）。
- 实测数据：未实测；计划通过 `-XX:+PrintGCDetails` 或 NMT 对比自定义加载器创建/卸载前后 Metaspace 变化。
- 成本与容量边界：类数量与 Metaspace 正相关，需监控。

## 方案权衡

| 方案 | 收益 | 代价/复杂度 | 运维与成本 | 适用边界 |
|---|---|---|---|---|
| 默认双亲委派（本文） | 安全、类唯一性稳定 | 无法隔离同名依赖 | 低 | 绝大多数应用 |
| 破坏委派（Webapp/SPI） | 隔离/扩展灵活 | 类唯一性复杂、调试难 | 中 | 容器、插件框架 |
| 模块化（JPMS） | 显式依赖、强封装 | 迁移成本高 | 高 | JDK 9+ 新项目 |

## 项目映射

- 交易/配置项目使用 Spring Boot 默认类加载机制，不自定义；此处只作机制理解。
- 计划实验：性能实验室新增类加载实验（未实现）。

## 验收

- 机器：暂无（计划脚本 + 断言）。
- 个人：能画出双亲委派流程、解释 SPI 为何要线程上下文加载器、说明 Metaspace 泄漏根因。
- 判定人：学习者 + 评审。

## 演进与复盘

- 规模增长后的瓶颈：依赖爆炸导致的类冲突。
- 迁移与回退路径：从自定义加载器回退到默认委派。
- 技术债与下一步：补充实验（自定义加载器 + 类卸载观测）。
