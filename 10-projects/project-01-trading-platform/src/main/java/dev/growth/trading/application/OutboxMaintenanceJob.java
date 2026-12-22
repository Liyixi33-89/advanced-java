package dev.growth.trading.application;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.LocalDateTime;

/**
 * T-P2 定时任务：投递 Outbox、释放过期预占。默认关闭（trading.jobs.enabled=false），
 * 生产由配置开启；测试直接调用 service 方法避免时间依赖。
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "trading.jobs.enabled", havingValue = "true")
public class OutboxMaintenanceJob {
    private final OutboxDispatcher dispatcher;
    private final StockReserveExpiryService expiryService;

    public OutboxMaintenanceJob(OutboxDispatcher dispatcher, StockReserveExpiryService expiryService) {
        this.dispatcher = dispatcher;
        this.expiryService = expiryService;
    }

    @Scheduled(fixedDelayString = "${trading.jobs.dispatch-interval-ms:1000}")
    public void dispatch() {
        dispatcher.dispatchOnce();
    }

    @Scheduled(fixedDelayString = "${trading.jobs.expiry-interval-ms:60000}")
    public void expireReserves() {
        expiryService.releaseExpired(LocalDateTime.now());
    }
}