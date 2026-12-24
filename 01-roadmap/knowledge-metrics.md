# 知识建设指标（三个维度分开看）

> 不能把“专题目录数量”当作“知识正文建设完成率”。以下指标由脚本统计，更新命令：`python tools/knowledge_metrics.py`。
> 统计口径是资产，不是个人能力；个人状态见 [learning-progress.md](learning-progress.md)。

## 指标定义

1. **索引与正文覆盖**：统计 `02～09` 的模块及专题入口；模块首页不是具体专题，不纳入专题正文覆盖率分母。
2. **知识正文状态**：按正文元数据 `status` 统计 `draft/reviewed/experimentally-verified`。实验不能替代方案评审，架构类主题可用评审和 ADR 验收。
3. **实验资产与个人验收**：实验报告文件数与个人 `completed` 分开统计。报告数量不是当次实验通过数，也不代表个人掌握。

## 当前快照（2026-12-24，基线 `150eb4a`）

| 指标 | 数值 | 说明 |
|---|---|---|
| 模块及专题入口 | 90 | 8 个一级模块首页，82 个专题入口 |
| 已建正文主题目录 | 82（85 篇正文） | 其余 8 个仅索引目录均为一级模块首页，不是 8 个缺正文的专题 |
| 正文状态 | 71 draft / 0 reviewed / 14 experimentally-verified | 14/85 为标记已验证比例，不是知识完成率 |
| 个人 completed | 0 | 尚未评审 |
| 实验验证报告 | 21（E01～E21） | 历史报告，非本轮重跑；E16～E21 新增于 2026-12-24 |

> 2026-12-24 新增 10 个专题：class-loading、dynamic-proxy、bytecode、java-io；spring-ioc、spring-aop-tx（E16 已验）、spring-boot-autoconfig、jdbc-hikari（E19 已验）；network-tcp、linux-os。新增 E20 Redis 锁 → `distributed-lock-fencing` 升 experimentally-verified；新增 E21 Saga/TCC → `outbox-transaction-messages` 升 experimentally-verified。

## 使用

- 每次新增/修改知识正文后运行脚本并更新快照。
- 任何 `experimentally-verified` 必须有真实实验报告链接和 PASS 证据；`check_repository.py` 会拒绝缺实验证据的虚假 verified。
- 禁止为了“凑完成率”生成批量 placeholder 正文；`draft` 必须写出实际可评审内容。
