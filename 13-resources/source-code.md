# 源码定位方式

> 不把某次读到的内部实现当成跨版本事实。线程池试点的源码结论只基于本机 JDK 21.0.12.1。

## JDK 源码

1. 本机 `JDK_HOME/lib/src.zip`，用 `javac -version` 确认版本后解压定位。
2. OpenJDK 仓库对应版本分支（如 `jdk21u`）；本轮未联网核查具体提交。
3. 记录四要素：**版本、类#方法、源码路径、核对状态**。示例格式见 [知识模板](../.ai/templates/knowledge.md)。

## 线程池试点已定位的类

| 版本 | 类 / 方法 | 位置 | 核对状态 |
|---|---|---|---|
| Temurin 21.0.12.1 | `java.util.concurrent.ThreadPoolExecutor#execute` | `java.base/java/util/concurrent/ThreadPoolExecutor.java` | 本机 src.zip 核对 |
| Temurin 21.0.12.1 | `#addWorker` | 同上 | 本机 src.zip 核对 |
| Temurin 21.0.12.1 | `#runWorker` | 同上 | 本机 src.zip 核对 |

> AQS 等内部方法在不同 JDK 版本有变化，不可照搬旧版调用链。

## 其他组件

MySQL / Redis / Kafka / RocketMQ 源码在真正进入对应模块时再固定版本并登记；当前只保留入口，不写未经核对的类名与方法。
