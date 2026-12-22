package dev.growth.scheduler.application;

import dev.growth.scheduler.common.BizException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * S-P2 分片分配：把任务的分片分配给在线 Worker（稳定哈希/最大分散），
 * 使用 assign_version 单调递增，旧版本分配延迟到达时被条件更新拒绝（fencing）。
 */
@Service
public class ShardService {
    private final JdbcTemplate jdbc;
    private final JobRepository jobRepository;

    public ShardService(JdbcTemplate jdbc, JobRepository jobRepository) {
        this.jdbc = jdbc;
        this.jobRepository = jobRepository;
    }

    /** 重新分配任务分片到在线 Worker；返回分配结果（shardIndex → workerId）。 */
    public Map<String, Object> assign(String jobKey) {
        Map<String, Object> job = jobRepository.findJob(jobKey);
        if (job == null) {
            throw new BizException("2001", "任务不存在");
        }
        long jobId = ((Number) job.get("id")).longValue();
        int shardTotal = ((Number) job.get("shard_total")).intValue();
        List<Map<String, Object>> workers = jobRepository.onlineWorkers();
        if (workers.isEmpty()) {
            throw new BizException("4002", "没有在线 Worker 可分配");
        }
        long nextVersion = nextAssignVersion(jobId);
        List<Map<String, Object>> assignments = new ArrayList<>();
        for (int shard = 0; shard < shardTotal; shard++) {
            String workerId = String.valueOf(workers.get(shard % workers.size()).get("worker_id"));
            upsertAssignment(jobId, shard, workerId, nextVersion);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("shardIndex", shard);
            row.put("workerId", workerId);
            assignments.add(row);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("jobKey", jobKey);
        out.put("assignVersion", nextVersion);
        out.put("assignments", assignments);
        return out;
    }

    /**
     * 旧版本分配（assignVersion 小于当前值）写入被拒绝。
     */
    public boolean applyAssignmentIfNewer(long jobId, int shardIndex, String workerId, long assignVersion) {
        int updated = jdbc.update("UPDATE shard_assignment SET worker_id = ?, assign_version = ?, assigned_at = NOW(3) " +
                        "WHERE job_id = ? AND shard_index = ? AND assign_version < ?",
                workerId, assignVersion, jobId, shardIndex, assignVersion);
        if (updated == 1) {
            return true;
        }
        Integer exists = jdbc.queryForObject(
                "SELECT COUNT(*) FROM shard_assignment WHERE job_id = ? AND shard_index = ?",
                Integer.class, jobId, shardIndex);
        if (exists != null && exists > 0) {
            return false;
        }
        try {
            jdbc.update("INSERT INTO shard_assignment(job_id, shard_index, worker_id, assign_version) VALUES (?,?,?,?)",
                    jobId, shardIndex, workerId, assignVersion);
            return true;
        } catch (org.springframework.dao.DuplicateKeyException race) {
            return false;
        }
    }

    /**
     * S-P3 一致性哈希重平衡：把分片按一致性哈希环分配给在线 Worker，只迁移必要分片。
     * 返回 {moved: [分片迁移记录], unchanged: 未变化数量, assignVersion}。
     */
    public Map<String, Object> rebalance(String jobKey) {
        Map<String, Object> job = jobRepository.findJob(jobKey);
        if (job == null) {
            throw new BizException("2001", "任务不存在");
        }
        long jobId = ((Number) job.get("id")).longValue();
        int shardTotal = ((Number) job.get("shard_total")).intValue();
        List<Map<String, Object>> workers = jobRepository.onlineWorkers();
        if (workers.isEmpty()) {
            throw new BizException("4002", "没有在线 Worker 可分配");
        }
        java.util.List<String> workerIds = new ArrayList<>();
        for (Map<String, Object> w : workers) {
            workerIds.add(String.valueOf(w.get("worker_id")));
        }
        ConsistentHashRing ring = new ConsistentHashRing(160, workerIds);
        Map<Integer, String> before = new java.util.LinkedHashMap<>();
        for (Map<String, Object> row : list(jobKey)) {
            before.put(((Number) row.get("shard_index")).intValue(), String.valueOf(row.get("worker_id")));
        }
        long nextVersion = nextAssignVersion(jobId);
        List<Map<String, Object>> moved = new ArrayList<>();
        int unchanged = 0;
        for (int shard = 0; shard < shardTotal; shard++) {
            String workerId = ring.ownerOf("shard-" + shard);
            String previous = before.get(shard);
            upsertAssignment(jobId, shard, workerId, nextVersion);
            if (previous != null && !previous.equals(workerId)) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("shardIndex", shard);
                row.put("from", previous);
                row.put("to", workerId);
                moved.add(row);
            } else {
                unchanged++;
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("jobKey", jobKey);
        out.put("assignVersion", nextVersion);
        out.put("moved", moved);
        out.put("unchanged", unchanged);
        return out;
    }

    private void upsertAssignment(long jobId, int shardIndex, String workerId, long assignVersion) {
        appliedOrInserted(jobId, shardIndex, workerId, assignVersion);
    }

    private boolean appliedOrInserted(long jobId, int shardIndex, String workerId, long assignVersion) {
        int updated = jdbc.update("UPDATE shard_assignment SET worker_id = ?, assign_version = ?, assigned_at = NOW(3) " +
                        "WHERE job_id = ? AND shard_index = ? AND assign_version < ?",
                workerId, assignVersion, jobId, shardIndex, assignVersion);
        if (updated == 1) {
            return true;
        }
        Integer exists = jdbc.queryForObject(
                "SELECT COUNT(*) FROM shard_assignment WHERE job_id = ? AND shard_index = ?",
                Integer.class, jobId, shardIndex);
        if (exists != null && exists > 0) {
            return false;
        }
        jdbc.update("INSERT INTO shard_assignment(job_id, shard_index, worker_id, assign_version) VALUES (?,?,?,?)",
                jobId, shardIndex, workerId, assignVersion);
        return true;
    }

    private long nextAssignVersion(long jobId) {
        Long max = jdbc.queryForObject("SELECT COALESCE(MAX(assign_version),0) FROM shard_assignment WHERE job_id = ?",
                Long.class, jobId);
        return (max == null ? 0 : max) + 1;
    }

    public List<Map<String, Object>> list(String jobKey) {
        Map<String, Object> job = jobRepository.findJob(jobKey);
        if (job == null) {
            throw new BizException("2001", "任务不存在");
        }
        long jobId = ((Number) job.get("id")).longValue();
        return jdbc.queryForList("SELECT shard_index, worker_id, assign_version FROM shard_assignment " +
                "WHERE job_id = ? ORDER BY shard_index", jobId);
    }

    /** 查找某分片当前被分配的 Worker（用于重派判断）。 */
    public String workerFor(long jobId, int shardIndex) {
        return jdbc.query("SELECT worker_id FROM shard_assignment WHERE job_id = ? AND shard_index = ?",
                rs -> rs.next() ? rs.getString(1) : null, jobId, shardIndex);
    }
}