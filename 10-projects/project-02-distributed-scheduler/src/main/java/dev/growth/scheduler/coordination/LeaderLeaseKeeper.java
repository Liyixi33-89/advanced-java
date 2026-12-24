package dev.growth.scheduler.coordination;

import dev.growth.scheduler.common.SchedulerMetrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * S-P3 Leader 租约续期 + 失效重选：
 * - 当前是 Leader 时调用 {@link EtcdLeaderElector#keepAlive()} 续约租约；
 * - keepAlive 失败（etcd 不可达 / 租约过期 / 被抢占）→ 标记失去 Leader，下一轮尝试重新 campaign；
 * - 本节点不是 Leader 时尝试 campaign（抢占空位）；已有 Leader 时 campaign 失败（fenceToken=0）保持非 Leader。
 * 该循环是「etcd 不可用 → 停调度」的关键：etcd 挂了续约失败 → 不再触发新执行。
 */
@Component
public class LeaderLeaseKeeper {
    private static final Logger log = LoggerFactory.getLogger(LeaderLeaseKeeper.class);

    private final EtcdLeaderElector elector;
    private final SchedulerMetrics metrics;
    private final String nodeId;
    private final boolean autoCampaign;
    private final long leaseTtlMs;
    private volatile boolean running;
    private volatile long lastKeepAliveEpochMs;
    /** 上次续约时的 fenceToken：新任期（token 变化）不复用旧时间戳。 */
    private volatile long lastKeepAliveToken;

    public LeaderLeaseKeeper(EtcdLeaderElector elector, SchedulerMetrics metrics,
                             @Value("${scheduler.loop.node-id:}") String nodeId,
                             @Value("${scheduler.loop.auto-campaign:true}") boolean autoCampaign,
                             @Value("${scheduler.etcd.lease-ttl-seconds:5}") long leaseTtlSeconds) {
        this.elector = elector;
        this.metrics = metrics;
        this.nodeId = nodeId == null || nodeId.isBlank()
                ? "node-" + java.util.UUID.randomUUID().toString().substring(0, 8) : nodeId;
        this.autoCampaign = autoCampaign;
        this.leaseTtlMs = leaseTtlSeconds * 1000L;
    }

    public String nodeId() {
        return nodeId;
    }

    public void start() {
        running = true;
    }

    public void stop() {
        running = false;
    }

    public boolean isRunning() {
        return running;
    }

    /**
     * 执行一轮租约维护（测试可直接调用，不依赖调度器）：
     * - 是 Leader：keepAlive 成功 → 续约；失败 → 丢 Leader（metrics 记 keepalive_failed）；
     * - 非 Leader：自动竞选，成功 → 记 recampaign。
     * 返回当前是否仍为该 Leader。
     */
    public boolean tick() {
        boolean leader = elector.isLeader(nodeId) && elector.fenceToken() > 0;
        if (leader) {
            boolean alive = elector.keepAlive();
            if (alive) {
                lastKeepAliveEpochMs = System.currentTimeMillis();
                lastKeepAliveToken = elector.fenceToken();
                metrics.inc("leader.keepalive_ok");
                return true;
            }
            metrics.inc("leader.keepalive_failed");
            lastKeepAliveEpochMs = 0;
            lastKeepAliveToken = 0;
            log.warn("leader lease lost for node={} (etcd unavailable or lease expired)", nodeId);
            return false;
        }
        if (!autoCampaign) {
            return false;
        }
        long token = elector.campaign(nodeId);
        if (token > 0) {
            lastKeepAliveEpochMs = System.currentTimeMillis();
            lastKeepAliveToken = token;
            metrics.inc("leader.recampaign");
            log.info("node={} became leader with fenceToken={}", nodeId, token);
            return true;
        }
        return false;
    }

    /** 当前租约是否仍有效（不触发网络调用；超 TTL 未续约视为失效）。 */
    public boolean holdsLease() {
        if (!elector.isLeader(nodeId) || elector.fenceToken() <= 0) {
            return false;
        }
        long currentToken = elector.fenceToken();
        long recorded = lastKeepAliveEpochMs;
        // 新任期（token 变化，如新 campaign）还没有过期信息 → 视为有效
        if (lastKeepAliveToken != currentToken) {
            return true;
        }
        if (recorded == 0) {
            return false;
        }
        return System.currentTimeMillis() - recorded < leaseTtlMs;
    }

    /** 供测试注入：模拟「已经很久没续约」（etcd 不可用后租约过期）。 */
    public void forceLastKeepAliveForTest(long epochMs) {
        this.lastKeepAliveEpochMs = epochMs;
        this.lastKeepAliveToken = elector.fenceToken();
    }
}