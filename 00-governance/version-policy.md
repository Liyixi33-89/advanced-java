# 版本政策

## 本轮实际环境

2026-12-08 本机：Temurin OpenJDK 21.0.12.1，Maven 3.9.14，Windows 11 / Windows PowerShell。
线程池试点仅用 JDK 标准库，目标 Java 21；不新增第三方 Java 库，不自动安装组件。
POM 固定已核对本地缓存的插件版本，Maven 离线验证与 JDK 原生命令分别留证。
2026-12-09 补充：resources 3.3.1、compiler 3.14.0、surefire 3.5.3、jar 3.4.2；Maven 仅编译打包，行为断言走 `tools/verify-thread-pool.ps1`。
未使用额外 antrun 测试执行插件：其 Ant 1.10.12 依赖未在本机缓存，离线试跑失败后移除，未下载新依赖。

## 待选技术

Spring Boot / Cloud / Alibaba、MySQL、Redis、RocketMQ、etcd 的具体版本在项目实施前做 ADR，核对官方兼容矩阵、支持周期和客户端/服务端组合。
历史 Boot 3.2 / Cloud 2023 等建议不代表 2026 推荐或已认证。不要写“最新稳定”充当具体版本，不硬编码没有来源的 LTS 截止日。

## 升级

固定精确版本与复現环境；升级先在分支跑编译、契约、功能、故障测试，再更新 ADR 与报告。
协议变化有 schemaVersion 和兼容策略；破坏性变更说明迁移与回退。
JDK 源码内部实现会变化，例如 AQS 的旧版方法不可直接当 JDK 21 调用链，必须定位当前版本源码。

版本来源索引：[官方文档](../13-resources/official-docs.md) 与 [源码](../13-resources/source-code.md)。此轮未联网核查所有组件，选择留到实际项目开始。

## 依赖与兼容性强化（2026-12-18）

- Java 实验室新增 test scope `junit-jupiter:5.12.2`，已核对本机 m2 缓存和 Surefire 3.5.3；ADR 见 [ADR-003](../decisions/ADR-003-junit-test-framework.md)。
- 新增第三方依赖前必须：固定版本、查官方兼容矩阵、登记 ADR、确认离线/CI 可用；运行时代码仍无第三方 Java 库。
- CI 的 `security-check` 使用 OSV 扫描 POM；本地 `tools/check_security.py` 只做凭据/产物自检，不冒充 CVE 扫描。
- 任何组件升级必须更新 ADR、版本矩阵与验证报告，不直接改“最新版本”。
