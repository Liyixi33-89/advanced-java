# 论文与摘要索引

> 资料索引，未逐条联网核查。论文用于理解设计动机，不等于当前实现事实。

| 主题 | 论文 | 关注点 |
|---|---|---|
| 一致性 | *Time, Clocks, and the Ordering of Events in a Distributed System*（Lamport） | 偏序、逻辑时钟 |
| 共识 | *In Search of an Understandable Consensus Algorithm*（Ongaro & Ousterhout，Raft） | 选举、日志复制 |
| 容错 | *The Byzantine Generals Problem*（Lamport 等） | 故障模型边界 |
| 存储 | *The Google File System*（Ghemawat 等） | 大规模文件系统的取舍 |
| 计算 | *MapReduce*（Dean & Ghemawat） | 批处理与容错 |
| 可观测 | *Dapper, a Large-Scale Distributed Systems Tracing Infrastructure* | 链路追踪开销与采样 |
| 延迟 | *The Tail at Scale*（Dean & Barroso） | 长尾延迟与对冲 |

## 使用规则

引用论文结论时写清“论文中的假设”和“本系统是否满足该假设”；不满足就标注为不适用，不照搬结论。
