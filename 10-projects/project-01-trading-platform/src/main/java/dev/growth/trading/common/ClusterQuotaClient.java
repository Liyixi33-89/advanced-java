package dev.growth.trading.common;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPoolConfig;

import java.util.Set;

/**
 * 集群限流配额（集中式配额，按实例均分总配额）：
 * - 每个实例用自己的 key 注册并设置 TTL：quota:{name}:inst:{instanceId}（TTL 30s，由本实例周期续约）；
 * - 单实例 key 而不是共享 Hash，避免「一个实例续约顺带延长已下线实例」的问题——
 *   实例宕机后其 key 30s 自动过期，配额自动回收；
 * - 实例按「总配额 / 活跃实例数」拿本地令牌桶；
 * - Redis 不可达时 fail-safe：沿用上次成功算出的配额；从未成功过则按「至少 2 实例」保守取一半总配额，
 *   避免每实例都拿满总配额导致集群流量放大一倍。
 */
@Service
public class ClusterQuotaClient {
    private static final Logger log = LoggerFactory.getLogger(ClusterQuotaClient.class);
    private static final int KEY_TTL_SECONDS = 30;
    private static final String KEY_PREFIX = "quota:";
    private static final String INSTANCE_INFIX = ":inst:";

    private final String host;
    private final int port;
    private final String instanceId;
    private final boolean enabled;
    private final long syncIntervalMs;
    private volatile JedisPool pool;
    /** 上次成功同步得到的每实例配额；Redis 不可达时沿用。 */
    private volatile int lastGoodQuota;
    /** 上次成功同步的时间戳（毫秒）；用于缓存化，避免每次请求都访问 Redis。 */
    private volatile long lastSyncAt = 0L;

    @org.springframework.beans.factory.annotation.Autowired
    public ClusterQuotaClient(@Value("${trading.cluster-limit.redis-host:127.0.0.1}") String host,
                              @Value("${trading.cluster-limit.redis-port:6379}") int port,
                              @Value("${trading.cluster-limit.instance-id:}") String instanceId,
                              @Value("${trading.cluster-limit.enabled:false}") boolean enabled,
                              @Value("${trading.cluster-limit.sync-interval-ms:1000}") long syncIntervalMs) {
        this.host = host;
        this.port = port;
        this.instanceId = instanceId == null || instanceId.isBlank()
                ? "instance-" + java.util.UUID.randomUUID().toString().substring(0, 8) : instanceId;
        this.enabled = enabled;
        this.syncIntervalMs = Math.max(0, syncIntervalMs);
    }

    /** 便捷构造（测试用）：默认 1s 同步间隔。 */
    public ClusterQuotaClient(String host, int port, String instanceId, boolean enabled) {
        this(host, port, instanceId, enabled, 1000);
    }

    /**
     * 缓存化的配额查询：在 syncIntervalMs 内直接返回缓存的配额（不访问 Redis），
     * 超过间隔才重新向 Redis 同步（注册/续约/统计实例数）。
     * OrderGuard 每次请求调用本方法，避免每次 SCAN Redis。
     */
    public int cachedQuota(String name, int totalQuota) {
        if (!enabled) {
            return totalQuota;
        }
        long now = System.currentTimeMillis();
        int cached = lastGoodQuota;
        if (cached > 0 && now - lastSyncAt < syncIntervalMs) {
            return cached;
        }
        int quota = registerAndGetQuota(name, totalQuota);
        lastSyncAt = System.currentTimeMillis();
        return quota;
    }

    /** 强制立即同步（供测试/运维使用）。 */
    public int forceSync(String name, int totalQuota) {
        int quota = registerAndGetQuota(name, totalQuota);
        lastSyncAt = System.currentTimeMillis();
        return quota;
    }

    public long lastSyncAt() {
        return lastSyncAt;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public String instanceId() {
        return instanceId;
    }

    /** 注册/续约实例并返回它在集群中的配额（总配额 / 活跃实例数）。 */
    public int registerAndGetQuota(String name, int totalQuota) {
        if (!enabled) {
            return totalQuota;
        }
        try (Jedis jedis = pool().getResource()) {
            String selfKey = instanceKey(name, instanceId);
            jedis.setex(selfKey, KEY_TTL_SECONDS, String.valueOf(totalQuota));
            // 统计活跃实例：SCAN 匹配 quota:{name}:inst:*
            int instances = 0;
            String pattern = instancePrefix(name) + "*";
            String cursor = "0";
            do {
                redis.clients.jedis.ScanResult<String> result = jedis.scan(cursor,
                        new redis.clients.jedis.ScanParams().match(pattern).count(100));
                cursor = result.getCursor();
                instances += result.getResult().size();
            } while (!"0".equals(cursor));
            if (instances <= 0) {
                instances = 1;
            }
            int perInstance = Math.max(1, totalQuota / instances);
            lastGoodQuota = perInstance;
            return perInstance;
        } catch (RuntimeException e) {
            int fallback = lastGoodQuota > 0 ? lastGoodQuota : Math.max(1, totalQuota / 2);
            log.warn("cluster quota unavailable, fallback quota={} (lastGood={}): {}",
                    fallback, lastGoodQuota, e.getMessage());
            return fallback;
        }
    }

    /** 当前活跃实例数（按 quota:{name}:inst:* 计数；实例 key 带 TTL，宕机自动过期）。 */
    public int activeInstances(String name) {
        if (!enabled) {
            return 1;
        }
        try (Jedis jedis = pool().getResource()) {
            Set<String> keys = jedis.keys(instancePrefix(name) + "*");
            return keys == null ? 0 : keys.size();
        } catch (RuntimeException e) {
            return 0;
        }
    }

    public void clear(String name) {
        if (!enabled) {
            return;
        }
        try (Jedis jedis = pool().getResource()) {
            Set<String> keys = jedis.keys(instancePrefix(name) + "*");
            if (keys != null && !keys.isEmpty()) {
                jedis.del(keys.toArray(new String[0]));
            }
        } catch (RuntimeException ignored) {
            // best-effort
        }
    }

    private static String instancePrefix(String name) {
        return KEY_PREFIX + name + INSTANCE_INFIX;
    }

    private static String instanceKey(String name, String instanceId) {
        return instancePrefix(name) + instanceId;
    }

    private JedisPool pool() {
        JedisPool current = pool;
        if (current == null) {
            synchronized (this) {
                if (pool == null) {
                    JedisPoolConfig config = new JedisPoolConfig();
                    config.setMaxTotal(8);
                    config.setMaxIdle(4);
                    pool = new JedisPool(config, host, port, 500);
                }
                current = pool;
            }
        }
        return current;
    }

    @PreDestroy
    public void close() {
        if (pool != null) {
            pool.close();
        }
    }
}