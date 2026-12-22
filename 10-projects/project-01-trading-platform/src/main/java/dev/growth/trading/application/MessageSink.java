package dev.growth.trading.application;

/**
 * 消息投递抽象（T-P2 占位）：生产接入真实 MQ 时可替换实现；测试可注入故障模拟。
 */
public interface MessageSink {
    /** 返回 true 表示投递成功；false 或抛出异常视为失败。 */
    boolean deliver(String eventId, String eventType, String aggregateId, String payload);
}