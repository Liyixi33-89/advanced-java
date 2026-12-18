# Java Senior Backend Growth

中级 Java 后端进阶到高级：从模块交付，转向系统架构、性能治理、稳定性保障和技术决策。

仓库：[advanced-java](https://github.com/Liyixi33-89/advanced-java)。本地根目录就是仓库，不再创建嵌套 Git 仓库。

## 从这里开始

1. [工作约定](AGENTS.md) → [治理规则](00-governance/README.md)。
2. [能力矩阵](01-roadmap/competency-matrix.md) → [阶段计划](01-roadmap/phase-plan.md)。
3. [线程池试点任务](02-java-advanced/thread-pool/task.md) → [知识文档](02-java-advanced/thread-pool/thread-pool-executor.md)。
4. 先预测行为，再运行 [实验室](10-projects/project-04-performance-lab/thread-pool/README.md)，完成练习和答辩。
5. 按 [学习流程](00-governance/learning-workflow.md) 留证，在 [学习进度](01-roadmap/learning-progress.md) 评审；自动测试不代替个人验收。

## 分层索引

| 区域 | 入口 | 作用 |
|---|---|---|
| 治理 | [00-governance](00-governance/README.md) | 规范、Gate、版本、词汇 |
| 学习管理 | [01-roadmap](01-roadmap/README.md) | 六域能力、五阶段、个人进度 |
| Java 深度 | [02-java-advanced](02-java-advanced/README.md) | JVM、并发、源码 |
| 数据架构 | [03-database-architecture](03-database-architecture/README.md) | MySQL、Redis、迁移 |
| 分布式 | [04-distributed-system](04-distributed-system/README.md) | 一致性、事务、协调 |
| 中间件 | [05-middleware-architecture](05-middleware-architecture/README.md) | 组件机制与选型 |
| 架构 | [06-system-architecture](06-system-architecture/README.md) | 建模、边界、演进 |
| 性能 | [07-performance-engineering](07-performance-engineering/README.md) | 压测、容量、瓶颈 |
| 稳定性 | [08-high-availability](08-high-availability/README.md) | 故障、容灾、SLO |
| 工程治理 | [09-engineering-governance](09-engineering-governance/README.md) | 质量、安全、成本 |
| 实战 | [10-projects](10-projects/README.md) | 三项目顺序推进，实验室先行 |
| 案例 | [11-architecture-cases](11-architecture-cases/README.md) | 真实证据与案例分析 |
| 表达 | [12-interview](12-interview/README.md) | 原理、排障、决策答辩 |
| 资料 | [13-resources](13-resources/README.md) | 官方文档、源码、论文 |
| 跨领域 | [14-cross-domain](14-cross-domain/README.md) | API 契约、数据一致性、可观测性、生产事故管理 |
| 决策 | [decisions](decisions/README.md) | ADR 唯一入口与状态 |
| AI | [.ai](.ai/README.md) | 固定任务与模板，不存知识正文 |

## 当前范围

已建设规则、目录索引、线程池试点及机器验证工具；其他主题只建立有前置、顺序和 Gate 的模块索引，**未批量生成知识正文**。
三大项目尚未实现。历史手册保留在 [docs/advanced-java](docs/advanced-java/README.md)，含示意代码、示例数据及待纠正问题，不是生产经验或验收成果。

## 本地验证

```powershell
python tools/check_repository.py
powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-thread-pool.ps1
```

第一条检查索引、相对链接、代码围栏、YAML 元数据、证据匹配与重复正文，不验证全部技术正确性或 Mermaid 渲染。
第二条用本机 JDK 21 编译并运行实验室；Maven 离线 `verify` 现在还会执行 JUnit 7 项行为测试，详见实验 README 与实际验证报告。
`python tools/check_security.py` 与 `python tools/knowledge_metrics.py` 分别做发布卫生和三指标统计；GitHub Actions 见 `.github/workflows/`。

## 贡献

按 [CONTRIBUTING.md](CONTRIBUTING.md) 提交。不要提交 token、私钥、环境文件、日志中的个人信息、`target/`、`.build/` 或临时目录。
