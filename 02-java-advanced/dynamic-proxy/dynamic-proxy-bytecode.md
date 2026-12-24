---
topic-id: dynamic-proxy-bytecode
stage: L-P1
status: draft
target-level: L4
evidence: theory + source-verified + experiment
env: Temurin OpenJDK 21.0.12.1 / Windows 11；实验 E16 已覆盖 Spring 代理失效现象
prerequisites:

  - ../../01-roadmap/phase-plan.md
  - ../class-loading/class-loading-mechanism.md
updated: 2026-12-24
---

# 动态代理与字节码增强

## 学习目标

能解释 JDK 动态代理与 CGLIB 的差异（接口 vs 子类）、Spring AOP 默认代理选择、代理导致 `@Transactional`/`@Async` 自调用失效的根因；能说明静态代理、JDK Proxy、CGLIB、字节码增强（ASM/ByteBuddy/Java Agent）的适用边界。

## 前置检查

1. JDK 动态代理为什么只能代理接口？`InvocationHandler` 的 `invoke` 被谁调用？
2. CGLIB 如何生成代理类？为什么不能代理 `final` 类/方法？
3. Spring 对「有接口的 Bean」默认用哪种代理？什么时候切到 CGLIB？
4. 为什么自调用（`this.method()`）会绕过 `@Transactional`？E16 里哪条断言证明了它？
5. ByteBuddy / Java Agent 这类字节码增强和代理框架的区别是什么？

## 原理与架构

- **静态代理**：编译期手写包装类，代码侵入大、类爆炸。
- **JDK 动态代理**：`Proxy.newProxyInstance(loader, interfaces, handler)` 运行时生成实现接口的代理类（`$Proxy0`），所有方法调用委派给 `InvocationHandler#invoke`；只能代理接口。
- **CGLIB**：用 ASM 生成目标类的子类，覆盖非 `final` 方法并织入回调（`MethodInterceptor`）；不能代理 `final` 类/方法/构造器注入问题。
- **Spring AOP 代理选择**：`spring.aop.proxy-target-class`（默认 true → CGLIB；为 false 且存在接口 → JDK Proxy）。Spring 6 中 `ProxyTargetClass` 默认开启。
- **自调用失效**：代理逻辑在「代理对象」上，`this.method()` 走的是原始对象的真实方法，不经过代理拦截器——E16 的 `selfInvocationBypassesProxy` 断言已验证（`@Transactional` 自调用不回滚）。
- **字节码增强**：ASM（底层）、ByteBuddy（高层）、Java Agent（`premain`/`agentmain` + `Instrumentation`）可在类加载时改写字节码，用于监控、链路追踪、Mock、性能。

```mermaid
flowchart LR
  A[调用方] --> B[代理对象 $Proxy0 / CGLIB 子类]
  B --> C[InvocationHandler / MethodInterceptor]
  C --> D[目标对象真实方法]
  B -.->|this.method 直调| D
```

## 源码定位

| 版本 | 类 / 方法 | 源码路径 | 核对状态 |
|---|---|---|---|
| JDK 21.0.12.1 | `Proxy#newProxyInstance`、`Proxy#getProxyClass` | `java.base/java/lang/reflect/Proxy.java` | 资料索引 |
| JDK 21.0.12.1 | `AnnotationInvocationHandler`（JDK 内部示例） | `java.base/sun/reflect/annotation/AnnotationInvocationHandler.java` | 资料索引 |
| Spring 6.1.6 | `SpringProxy` / `CglibAopProxy` | `org.springframework.aop.framework` | 由 E16 实验侧面验证（代理生效/失效） |

> 不跨 JDK 版本照搬内部实现；CGLIB 在 Spring 中已内嵌（repackaged）。

## 最小实现

- 代码位置：E16 实验 `10-projects/project-04-performance-lab/e16-spring-tx`（Spring CGLIB 代理下的 `@Transactional` 生效/失效）。
- 实验证据：`selfInvocationBypassesProxy OK selfCallRow=true directRow=false`、`privateTransactionalIgnored OK row=true`（见 E16 verification）。
- 计划补充：纯 JDK Proxy vs CGLIB 对比 demo（未实现）。

## 业务场景

- 适用：声明式事务、缓存、日志、鉴权、限流、链路追踪、Mock 测试。
- 不适用：性能极敏感路径（代理有额外栈帧与反射开销）；`final` 类/方法无法用 CGLIB。
- 规模假设：示例，非实测。

## 故障与边界

| 异常 | 触发条件 | 系统表现 | 恢复/规避 |
|---|---|---|---|
| 自调用失效 | 同类 `this.method()` | 事务/缓存/异步不生效 | 拆类注入、`AopContext.currentProxy()` |
| `final` 方法不被代理 | CGLIB 子类无法覆盖 | 注解不生效 | 避免 `final`；或改为接口代理 |
| 代理对象类型判断失败 | `instanceof` / 强转原类 | `ClassCastException` | 用接口编程或 `AopUtils` |
| JDK Proxy 无法代理类 | 无接口 | `IllegalArgumentException` | 引入接口或开启 CGLIB |
| 代理导致 `equals/hashCode` 异常 | 代理类未正确委派 | 集合行为异常 | 了解代理生成方式 |

## 性能

- 关注指标：代理调用开销（栈帧 + 反射）、CGLIB 生成类的元空间占用。
- 实测数据：未测；E16 只验证行为不测耗时。
- 成本与容量边界：代理每方法一次额外调用，通常可忽略，但热点路径需评估。

## 方案权衡

| 方案 | 收益 | 代价/复杂度 | 运维与成本 | 适用边界 |
|---|---|---|---|---|
| JDK 动态代理（本文） | JDK 内置、无依赖 | 只能代理接口 | 低 | 有接口的 Bean |
| CGLIB（Spring 默认） | 可代理类 | 生成子类、不能 `final` | 中 | 无接口 Bean |
| 字节码增强（ASM/ByteBuddy/Agent） | 无侵入、功能强 | 复杂、调试难、需版本适配 | 高 | 监控/追踪/框架 |

## 项目映射

- [E16 Spring 事务传播与失效](../../10-projects/project-04-performance-lab/e16-spring-tx/verification.md)：自调用/private 失效的真实证据。
- 交易/配置/调度三个项目均依赖 Spring AOP 代理（`@Transactional`、`@Scheduled`），理解代理是排查失效的前提。

## 验收

- 机器：E16 `mvn` / 脚本断言（已 PASS）。
- 个人：能画出自调用为何绕代理、能说出 Spring 默认代理类型、能解释 `final` 限制。
- 判定人：学习者 + 评审。

## 演进与复盘

- 规模增长后的瓶颈：大量代理类导致 Metaspace 增长。
- 迁移与回退路径：从 CGLIB 切回接口代理（`proxy-target-class=false`）。
- 技术债与下一步：补充 JDK Proxy vs CGLIB 对比实验。
