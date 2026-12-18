# 实验入口速查（根目录）

> 本文件按任务要求补齐，实验真源在性能实验室目录。

## 当前状态

- 实验路线：[experiment-roadmap.md](10-projects/project-04-performance-lab/experiment-roadmap.md)
- 已运行实验：仅 E01 线程池机制，状态为资产验证 PASS
- E02～E12：均为 `NOT_RUN`，需按顺序实现后补证据

## 入口

- [线程池实验 README](10-projects/project-04-performance-lab/thread-pool/README.md)
- [线程池验证报告](10-projects/project-04-performance-lab/thread-pool/verification.md)
- [知识说明](02-java-advanced/thread-pool/thread-pool-executor.md)

## 运行

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify-thread-pool.ps1
mvn -o -B -f 10-projects/project-04-performance-lab/thread-pool/pom.xml verify
```

实验结论只证明对应机制断言，不代表压测容量或个人能力等级；个人验收按 [验收标准](01-roadmap/assessment-standard.md) 执行。
