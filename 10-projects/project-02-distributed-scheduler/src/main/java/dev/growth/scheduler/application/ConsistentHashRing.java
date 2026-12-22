package dev.growth.scheduler.application;

import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * S-P3 分片重平衡：一致性哈希环（虚拟节点）。
 * - 每个 Worker 映射 vnodes 个虚拟节点（hash(workerId#i)）到环上；
 * - 分片按 hash(shardKey) 落到环上顺时针最近的虚拟节点 → 归属该 Worker；
 * - Worker 上下线时只有相邻区间的分片会迁移（最小迁移），避免全量重排。
 */
public final class ConsistentHashRing {
    private final TreeMap<Long, String> ring = new TreeMap<>();
    private final int vnodes;

    public ConsistentHashRing(int vnodes, java.util.List<String> workers) {
        this.vnodes = vnodes;
        for (String worker : workers) {
            add(worker);
        }
    }

    public void add(String worker) {
        for (int i = 0; i < vnodes; i++) {
            ring.put(hash(worker + "#" + i), worker);
        }
    }

    public void remove(String worker) {
        for (int i = 0; i < vnodes; i++) {
            ring.remove(hash(worker + "#" + i));
        }
    }

    /** 分片归属：顺时针最近的虚拟节点对应的 Worker；空环返回 null。 */
    public String ownerOf(String shardKey) {
        if (ring.isEmpty()) {
            return null;
        }
        long h = hash(shardKey);
        SortedMap<Long, String> tail = ring.tailMap(h);
        Long key = tail.isEmpty() ? ring.firstKey() : tail.firstKey();
        return ring.get(key);
    }

    public int size() {
        return ring.size();
    }

    /** FNV-1a 64 位哈希 + splitmix64 混淆，保证短字符串（如 shard-0）在环上均匀分布。 */
    private static long hash(String value) {
        long h = 0xcbf29ce484222325L;
        for (int i = 0; i < value.length(); i++) {
            h ^= value.charAt(i);
            h *= 0x100000001b3L;
        }
        h ^= (h >>> 33);
        h *= 0xff51afd7ed558ccdL;
        h ^= (h >>> 33);
        h *= 0xc4ceb9fe1a85ec53L;
        h ^= (h >>> 33);
        return h;
    }
}