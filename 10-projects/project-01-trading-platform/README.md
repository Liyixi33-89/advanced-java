# 项目一：高并发电商交易系统

> 状态：**planned**。尚未实现，不得把历史草案当作本项目产出。

## 考察重点

交易一致性、库存治理、性能优化、分布式事务与高可用。对应 [能力矩阵](../../01-roadmap/competency-matrix.md)的数据架构、分布式与架构建模域。

## 前置

- [线程池试点](../../02-java-advanced/thread-pool/task.md)完成个人验收
- L-P2 数据与 L-P3 分布式对应专题达到目标等级
- 具体技术版本做 ADR，依据 [版本政策](../../00-governance/version-policy.md)

## 阶段划分（T-Pn）

| 阶段 | 内容 | 产物 |
|---|---|---|
| T-P0 | 领域建模与边界、ADR | architecture、adr |
| T-P1 | 交易链路与库存一致性 | implementation、test-cases |
| T-P2 | 消息与分布式事务边界 | implementation、failure-analysis |
| T-P3 | 性能与高可用 | benchmark-report、故障演练 |
| T-P4 | 答辩与复盘 | interview-questions、retrospective |

## 验收

按 [质量 Gate](../../00-governance/quality-gates.md) 与 [能力验收标准](../../01-roadmap/assessment-standard.md)。机器测试通过不等于项目掌握；压测报告必须含硬件、负载、成功吞吐/拒绝率、P99 与原始数据。

## 边界

本目录是唯一实现载体。机制正文在 [02](../../02-java-advanced/README.md)、[03](../../03-database-architecture/README.md)、[04](../../04-distributed-system/README.md)，此处只链接不复制。历史草案见 [存档](../../docs/advanced-java/01-高并发电商交易系统.md)，仅参考。
