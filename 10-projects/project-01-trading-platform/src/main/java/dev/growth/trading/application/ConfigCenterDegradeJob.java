package dev.growth.trading.application;

import dev.growth.trading.common.ConfigCenterDegradeClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 配置中心降级开关定时刷新：把「手动 /api/degrade/refresh」升级为定时轮询。
 * 默认关闭（trading.config-center.refresh-enabled=false），开启后按 refresh-interval-ms 拉取
 * degrade.{name} 键并写入本地 DegradeSwitch；拉取失败时保留上次生效值（见 ConfigCenterDegradeClient）。
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "trading.config-center.refresh-enabled", havingValue = "true")
public class ConfigCenterDegradeJob {
    private final ConfigCenterDegradeClient client;

    public ConfigCenterDegradeJob(ConfigCenterDegradeClient client) {
        this.client = client;
    }

    @Scheduled(fixedDelayString = "${trading.config-center.refresh-interval-ms:10000}")
    public void refresh() {
        client.refresh();
    }
}