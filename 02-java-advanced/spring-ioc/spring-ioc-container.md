---
topic-id: spring-ioc-container
stage: L-P1
status: draft
target-level: L4
evidence: theory + source-verified
env: Spring Framework 6.1.6 / Spring Boot 3.2.5 / Temurin OpenJDK 21.0.12.1
prerequisites:

  - ../../01-roadmap/phase-plan.md
  - ../class-loading/class-loading-mechanism.md
updated: 2026-12-24
---

# Spring IoC 容器与 BeanDefinition

## 学习目标

能解释 `BeanFactory` 与 `ApplicationContext` 的关系、`refresh()` 的 12 个步骤、`BeanDefinition` 的注册与合并过程、`BeanPostProcessor` / `BeanFactoryPostProcessor` 的调用时机，并能说明「配置类为什么被 CGLIB 代理」（`@Configuration` + `proxyBeanMethods`）。

## 前置检查

1. `BeanFactory` 与 `ApplicationContext` 的区别？谁负责实例化？
2. `refresh()` 里 `invokeBeanFactoryPostProcessors` 与 `registerBeanPostProcessors` 的区别是什么？
3. `BeanDefinition` 是什么？`@Component` 是如何变成 `BeanDefinition` 的？
4. 为什么 `@Configuration` 类默认会被 CGLIB 代理？`proxyBeanMethods=false` 时行为有何不同？
5. Bean 的「实例化」与「初始化」分别是哪个阶段？`@PostConstruct` 在哪个阶段执行？

## 原理与架构

- **`BeanFactory`**：基础容器接口（`getBean`、`containsBean`、`getType`），`DefaultListableBeanFactory` 是核心实现，持有 `beanDefinitionMap`（名称 → `BeanDefinition`）与单例缓存 `singletonObjects`。
- **`ApplicationContext`**：在 `BeanFactory` 之上叠加事件发布、国际化、资源加载、AOP 等功能；`AbstractApplicationContext.refresh()` 定义容器启动模板方法。
- **`refresh()` 主干**（Spring 6.1.6 `AbstractApplicationContext#refresh`）：`prepareRefresh` → `obtainFreshBeanFactory` → `prepareBeanFactory` → `postProcessBeanFactory` → `invokeBeanFactoryPostProcessors` → `registerBeanPostProcessors` → `initMessageSource` → `initApplicationEventMulticaster` → `onRefresh` → `registerListeners` → `finishBeanFactoryInitialization`（实例化所有非懒加载单例）→ `finishRefresh`。
- **BeanDefinition 注册**：`AnnotatedBeanDefinitionReader` 扫描 `@Component`/`@Configuration`，生成 `AnnotatedGenericBeanDefinition` 放入 `beanDefinitionMap`；`@Bean` 方法在 `ConfigurationClassPostProcessor` 中被解析并注册。
- **配置类代理**：`ConfigurationClassPostProcessor` 为 `@Configuration` 类增强（CGLIB），保证 `@Bean` 方法互相调用时返回同一单例（`proxyBeanMethods=true` 默认）；`proxyBeanMethods=false` 时不代理，`@Bean` 方法直接调用会新建对象。
- **BeanPostProcessor**：在后置处理阶段对每个 Bean 实例做增强（`postProcessBeforeInitialization` / `postProcessAfterInitialization`），AOP 代理通常在 `postProcessAfterInitialization` 生成。
- **BeanFactoryPostProcessor**：在 Bean 实例化之前修改 `BeanDefinition` 或注册新定义；`ConfigurationClassPostProcessor` 本身就是一个 `BeanFactoryPostProcessor`。

```mermaid
flowchart TD
  A["refresh()"] --> B["obtainFreshBeanFactory"]
  B --> C["invokeBeanFactoryPostProcessors (解析 @Component/@Configuration/@Bean)"]
  C --> D["registerBeanPostProcessors"]
  D --> E["finishBeanFactoryInitialization (实例化单例)"]
  E --> F["finishRefresh"]
```

## 源码定位

| 版本 | 类 / 方法 | 源码路径 | 核对状态 |
|---|---|---|---|
| Spring Framework 6.1.6 | `AbstractApplicationContext#refresh` | `org.springframework.context.support.AbstractApplicationContext` | 资料索引（方法名与步骤顺序）；未逐行核对全部 12 步 |
| Spring Framework 6.1.6 | `ConfigurationClassPostProcessor#postProcessBeanDefinitionRegistry` | `org.springframework.context.annotation.ConfigurationClassPostProcessor` | 资料索引 |
| Spring Framework 6.1.6 | `DefaultListableBeanFactory#beanDefinitionMap` | `org.springframework.beans.factory.support.DefaultListableBeanFactory` | 资料索引 |
| Spring Boot 3.2.5 | `SpringApplication#run`、`AnnotationConfigServletWebServerApplicationContext` | `org.springframework.boot` | 资料索引 |

> 不跨版本照搬内部实现；Spring 5 → 6 的 `refresh()` 步骤有细微调整。

## 最小实现

- 代码位置：暂无独立实验；三个项目使用 Spring Boot 默认容器，未自定义 `BeanFactory`。
- 计划实验：用 `AnnotationConfigApplicationContext` 注册两个配置类，观察 `@Configuration` 代理（`proxyBeanMethods` true/false）下 `@Bean` 方法返回对象是否同一实例。
- 示意（伪代码）：

  ```text
  ctx = new AnnotationConfigApplicationContext(AppConfig.class)
  assert ctx.getBean("a") == ctx.getBean("a")      // 单例
  assert ctx.getBean(A.class) == ctx.getBean(A.class)
  ```

## 业务场景

- 适用：所有 Spring/Spring Boot 项目；理解 Bean 注册顺序、条件装配、依赖注入失败排查都依赖这套流程。
- 不适用：不涉及容器扩展点的小型脚本无需关心。
- 规模假设：示例，非实测。

## 故障与边界

| 异常 | 触发条件 | 系统表现 | 恢复/规避 |
|---|---|---|---|
| `NoSuchBeanDefinitionException` | 未注册或扫描路径不对 | 启动/调用失败 | 检查 `@ComponentScan` 与 BeanDefinition 注册 |
| 循环依赖（单例构造函数注入） | 构造器互相依赖 | 启动报错 | 改字段注入、`@Lazy`、重构依赖 |
| 配置类 `@Bean` 重复创建 | `proxyBeanMethods=false` 且互相调用 | 多实例、状态不一致 | 保持默认 true 或避免互相调用 |
| Bean 初始化失败 | `@PostConstruct` 抛异常 | 启动失败 | 检查初始化逻辑与依赖 |
| 懒加载未生效 | `@Lazy` 与 `@Autowired` 混用 | 首次调用才失败 | 明确懒加载边界 |

## 性能

- 关注指标：启动耗时（Bean 实例化数量）、单例缓存命中。
- 实测数据：未测；三个项目启动日志可观察 Bean 实例化数量。
- 成本与容量边界：Bean 数量与启动耗时正相关；`@Lazy` 可缩短启动但把风险后移。

## 方案权衡

| 方案 | 收益 | 代价/复杂度 | 运维与成本 | 适用边界 |
|---|---|---|---|---|
| Spring IoC 容器（本文） | 解耦、可扩展、声明式 | 启动耗时、黑盒调试难 | 低 | 绝大多数 Java 服务 |
| 手动 new + 工厂 | 可控、无反射 | 样板代码多 | 低 | 小工具/脚本 |
| 其他 DI 框架（Guice/Dagger） | 编译期注入、启动快 | 生态小 | 中 | 特定场景 |

## 项目映射

- 交易/调度/配置三个项目均为 Spring Boot 3.2.5 应用，`@Service`/`@Component`/`@Configuration` 全部走这套容器。
- [E16 Spring 事务传播与失效](../../10-projects/project-04-performance-lab/e16-spring-tx/verification.md) 中的代理与事务行为依赖容器创建代理对象。

## 验收

- 机器：暂无（计划脚本断言 `@Configuration` 代理行为）。
- 个人：能画出 `refresh()` 主干、解释 `BeanFactoryPostProcessor` 与 `BeanPostProcessor` 的时机、说明 `@Configuration` 代理原因。
- 判定人：学习者 + 评审。

## 演进与复盘

- 规模增长后的瓶颈：Bean 数量多导致启动慢、循环依赖增多。
- 迁移与回退路径：从 `@Configuration` 代理回退到 `proxyBeanMethods=false`（需确认无互相调用）。
- 技术债与下一步：补充 `refresh()` 流程实验。
