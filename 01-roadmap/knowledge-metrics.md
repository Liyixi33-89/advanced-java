# 知识建设指标（三个维度分开看）

> 不能把“专题目录数量”当作“知识正文建设完成率”。以下指标由脚本统计，更新命令：`python tools/knowledge_metrics.py`。
> 统计口径是资产，不是个人能力；个人状态见 [learning-progress.md](learning-progress.md)。

## 指标定义

1. **专题规划覆盖率**：`02～09` 下已存在主题 `README.md` 的数量 / 计划专题目录数。目前所有计划目录均有索引，说明“目录已建”，不代表正文完成。
2. **知识正文建设率**：拥有非占位知识正文（非 README）的主题目录数 / 专题入口数；按元数据 state 统计 `draft/reviewed/experimentally-verified`。
3. **实践与能力验收完成率**：有实验报告且个人状态为 `completed` 的条目数 / 计划任务数。当前只有 E01 资产验证，个人为 0。

## 当前快照（2026-12-18 执行记录）

| 指标 | 数值 | 说明 |
|---|---|---|
| 专题入口（规划覆盖） | 80 | 目录已有索引 |
| 已建正文主题目录 | 14/80（17 篇正文） | thread-pool、kafka、JMM、AQS、CHM、CF、ThreadLocal、虚拟线程、InnoDB、MVCC、索引、缓存一致性、Outbox、分布式锁、幂等、CAP |
| 仅索引占位目录 | 66/80 | 不批量生成，按顺序推进 |
| 个人 completed | 0 | 尚未评审 |
| 实验验证报告 | 12（E01～E12） | 机制断言，不代表压测；E02～E12 已运行通过 |

## 使用

- 每次新增/修改知识正文后运行脚本并更新快照。
- 任何 `experimentally-verified` 必须有真实实验报告链接和 PASS 证据；`check_repository.py` 会拒绝缺实验证据的虚假 verified。
- 禁止为了“凑完成率”生成批量 placeholder 正文；`draft` 必须写出实际可评审内容。
