# dynamic-proxy · 主题入口

> 内容状态：draft（正文已建，见 [动态代理与字节码增强](dynamic-proxy-bytecode.md)）；个人学习与验收仍待完成。

## 前置与顺序

先读 [所属模块](../README.md)，按其中学习顺序确认前置；再读 [阶段计划](../../01-roadmap/phase-plan.md)。
本主题执行“前置检查 → 原理/源码 → 最小实验 → 工程应用 → 方案评审 → 能力验收 → 复盘”，一次一个核心问题。

## 当前任务

读 [动态代理与字节码增强](dynamic-proxy-bytecode.md)，完成前置题与源码定位；后续计划用 JDK Proxy / CGLIB 对比实验验证「为什么注入接口还是类」「为什么 `@Transactional` 在自调用时失效」。

## Gate 与关联

服从 [质量 Gate](../../00-governance/quality-gates.md) 及所属模块特有判据；真实结果记录到 [学习进度](../../01-roadmap/learning-progress.md)，不得自动 completed。
项目实现从 [项目索引](../../10-projects/README.md) 选择；案例和答辩必须引用真实证据，不复制正文或编造经验。
