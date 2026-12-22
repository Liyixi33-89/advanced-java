package dev.growth.trading.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPoolConfig;

import jakarta.annotation.PreDestroy;
import java.util.Collections;
import java.util.List;

/**
 * 集群限流（集中式配额服务）最小实现：
 * - 由「配额服务」统一维护各实例的配额：key = quota:{name}:{instanceId} 值为分配到的配额；
 * - 实例启动/续约时向配额服务申请配额（Redis 中由服务端/调度方分配），实例按自己的配额做本地限流；
 * - 这样多实例的总配额 = 所有实例配额之和，不依赖每次请求访问 Redis（相比 Redis 每次计数限流少一次往返）。
 * 本实现提供「配额服务方」（ClusterQuotaServer）与「客户端方」（ClusterQuotaClient）的 Redis 键约定：
 *   HSET quota:{name}:instances {instanceId} {quota}   —— 实例注册（配额由服务方设定）
 *   EXPIRE key 30s                                     —— 实例心跳续约
 *   HGETALL quota:{name}:instances                     —— 实例读取当前总配额并均分
 * - 客户端拿到「均分后的本地配额」后使用本地令牌桶执行；Redis 不可达时回退本地默认配额。
 */
@Service
public class ClusterQuotaClient {
    private static final Logger log = LoggerFactory.getLogger(ClusterQuotaClient.class);

    private final String host;
    private final int port;
    private final String instanceId;
    private final boolean enabled;
    private volatile JedisPool pool;

    public ClusterQuotaClient(@Value("${trading.cluster-limit.redis-host:127.0.0.1}") String host,
                              @Value("${trading.cluster-limit.redis-port:6379}") int port,
                              @Value("${trading.cluster-limit.instance-id:}") String instanceId,
                              @Value("${trading.cluster-limit.enabled:false}") boolean enabled) {
        this.host = host;
        this.port = port;
        this.instanceId = instanceId == null || instanceId.isBlank()
                ? "instance-" + java.util.UUID.randomUUID().toString().substring(0, 8) : instanceId;
        this.enabled = enabled;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public String instanceId() {
        return instanceId;
    }

    /** 注册/续约实例并返回它在集群中的配额（总配额 / 实例数）。 */
    public int registerAndGetQuota(String name, int totalQuota) {
        if (!enabled) {
            return totalQuota;
        }
        String key = "quota:" + name + ":instances";
        try (Jedis jedis = pool().getResource()) {
            jedis.hset(key, instanceId, String.valueOf(totalQuota));
            jedis.expire(key, 30);
            Long count = jedis.hlen(key);
            if (count == null || count == 0) {
                return totalQuota;
            }
            int perInstance = (int) Math.max(1, totalQuota / count);
            jedis.hset(key, instanceId, String.valueOf(perInstance));
            return perInstance;
        } catch (RuntimeException e) {
            log.warn("cluster quota unavailable, using total quota locally: {}", e.getMessage());
            return totalQuota;
        }
    }

    /** 当前活跃实例数（过期实例由 Redis 过期键自动清理；本实现用 HKEYS 统计，未做单实例 TTL）。 */
    public int activeInstances(String name) {
        if (!enabled) {
            return 1;
        }
        try (Jedis jedis = pool().getResource()) {
            Long size = jedis.hlen("quota:" + name + ":instances");
            return size == null ? 0 : size.intValue();
        } catch (RuntimeException e) {
            return 0;
        }
    }

    public void clear(String name) {
        if (!enabled) {
            return;
        }
        try (Jedis jedis = pool().getResource()) {
            jedis.del("quota:" + name + ":instances");
        } catch (RuntimeException ignored) {
            // best-effort
        }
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