package dev.growth.config.application;

import dev.growth.config.common.BizException;
import dev.growth.config.domain.ConfigRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * C-P2 分批发布（BATCH）：
 * - 客户端按 clientId 稳定哈希分桶（0..batchTotal-1），只有 bucket < releasedBatches 才命中新版本；
 * - 每推进一批释放 1/total 客户端，全部释放后灰度结束、全量生效；
 * - 任意一批可失败（status=FAILED）并触发 AUTO_ROLLBACK 回滚到上一版本；
 * - 记录在 release_record（target_type=BATCH，target_value=releasedBuckets/batchTotal）。
 */
@Service
public class BatchReleaseService {
    private static final String TARGET_TYPE = "BATCH";

    private final ConfigRepository repository;
    private final JdbcTemplate jdbc;
    private final GrayReleaseService grayReleaseService;

    public BatchReleaseService(ConfigRepository repository, JdbcTemplate jdbc,
                               GrayReleaseService grayReleaseService) {
        this.repository = repository;
        this.jdbc = jdbc;
        this.grayReleaseService = grayReleaseService;
    }

    /** 启动分批发布：创建一条 BATCH 记录，初始释放 0 批（0/total）。 */
    @Transactional
    public Map<String, Object> startBatch(long appId, long version, int batchTotal, String operator) {
        Map<String, Object> v = repository.findVersion(appId, version);
        if (v == null) {
            throw new BizException("2001", "目标版本不存在");
        }
        if (!"PUBLISHED".equals(String.valueOf(v.get("status")))) {
            throw new BizException("2002", "只能对已发布版本分批发布");
        }
        if (batchTotal < 1 || batchTotal > 20) {
            throw new BizException("1001", "batchTotal 必须在 1~20 之间");
        }
        long versionId = ((Number) v.get("id")).longValue();
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO release_record(app_id, version_id, batch_no, target_type, target_value, status) " +
                            "VALUES (?,?,0,?,?,'RELEASING')", Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, appId);
            ps.setLong(2, versionId);
            ps.setString(3, TARGET_TYPE);
            ps.setString(4, "0/" + batchTotal);
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        long releaseId = key == null ? -1 : key.longValue();
        repository.insertAudit("default", "prod", String.valueOf(appId), "BATCH_START",
                "v" + version + " total=" + batchTotal, null, null,
                operator == null ? "anonymous" : operator);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("releaseId", releaseId);
        out.put("batchTotal", batchTotal);
        out.put("released", 0);
        out.put("status", "RELEASING");
        return out;
    }

    /** 推进一批：releasedBuckets+1；返回推进后的状态。 */
    @Transactional
    public Map<String, Object> advanceBatch(long releaseId, String operator) {
        Map<String, Object> row = findRelease(releaseId);
        if (row == null) {
            throw new BizException("2001", "分批发布记录不存在");
        }
        if (!"RELEASING".equals(String.valueOf(row.get("status")))) {
            throw new BizException("2002", "分批发布已结束: " + row.get("status"));
        }
        int[] progress = parseProgress(String.valueOf(row.get("target_value")));
        int released = progress[0];
        int total = progress[1];
        if (released >= total) {
            jdbc.update("UPDATE release_record SET status = 'SUCCESS', batch_no = ? WHERE id = ?", total, releaseId);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("releaseId", releaseId);
            out.put("released", total);
            out.put("batchTotal", total);
            out.put("status", "SUCCESS");
            return out;
        }
        int next = released + 1;
        jdbc.update("UPDATE release_record SET target_value = ?, batch_no = ? WHERE id = ?",
                next + "/" + total, next, releaseId);
        String status = next >= total ? "SUCCESS" : "RELEASING";
        if (next >= total) {
            jdbc.update("UPDATE release_record SET status = 'SUCCESS' WHERE id = ?", releaseId);
        }
        repository.insertAudit("default", "prod", String.valueOf(row.get("app_id")), "BATCH_ADVANCE",
                "release=" + releaseId + " " + next + "/" + total, null, null,
                operator == null ? "anonymous" : operator);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("releaseId", releaseId);
        out.put("released", next);
        out.put("batchTotal", total);
        out.put("status", status);
        return out;
    }

    /** 失败中止：标记 FAILED 并自动回滚到最新生效版本（关闭所有 RELEASING 记录）。 */
    @Transactional
    public Map<String, Object> abortBatch(long releaseId, String reason, String operator) {
        Map<String, Object> row = findRelease(releaseId);
        if (row == null) {
            throw new BizException("2001", "分批发布记录不存在");
        }
        long appId = ((Number) row.get("app_id")).longValue();
        // 先关闭所有 RELEASING（含自己）再标 FAILED，确保有记录可回滚
        int rolledBack = grayReleaseService.closeGray(appId);
        jdbc.update("UPDATE release_record SET status = 'FAILED' WHERE id = ? AND status IN ('RELEASING','AUTO_ROLLBACK')",
                releaseId);
        repository.insertAudit("default", "prod", String.valueOf(appId), "BATCH_ABORT",
                "release=" + releaseId + " reason=" + (reason == null ? "" : reason), null, null,
                operator == null ? "anonymous" : operator);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("releaseId", releaseId);
        out.put("status", "FAILED");
        out.put("autoRollbackClosed", rolledBack);
        return out;
    }

    /** 客户端命中判断：BATCH 且 bucket < released 才命中，返回目标版本；否则 null。 */
    public Long resolveBatchVersion(long appId, String clientId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT rr.target_value, cv.version FROM release_record rr " +
                        "JOIN config_version cv ON cv.id = rr.version_id " +
                        "WHERE rr.app_id = ? AND rr.target_type = ? AND rr.status IN ('RELEASING','SUCCESS') " +
                        "ORDER BY rr.id DESC", appId, TARGET_TYPE);
        for (Map<String, Object> row : rows) {
            int[] progress = parseProgress(String.valueOf(row.get("target_value")));
            int released = progress[0];
            int total = progress[1];
            if (total <= 0 || released <= 0) {
                continue;
            }
            int bucket = bucketOf(clientId, total);
            if (bucket < released) {
                return ((Number) row.get("version")).longValue();
            }
        }
        return null;
    }

    /** 稳定分桶：同一 clientId 始终落同一桶。 */
    public static int bucketOf(String clientId, int total) {
        String key = clientId == null ? "" : clientId;
        int hash = 0;
        for (int i = 0; i < key.length(); i++) {
            hash = 31 * hash + key.charAt(i);
        }
        return Math.floorMod(hash, total);
    }

    public List<Map<String, Object>> listBatches(long appId) {
        return jdbc.queryForList("SELECT id, app_id, version_id, batch_no, target_type, target_value, status " +
                "FROM release_record WHERE app_id = ? AND target_type = ? ORDER BY id DESC", appId, TARGET_TYPE);
    }

    public List<Map<String, Object>> listAllActive(long appId) {
        return jdbc.queryForList("SELECT id, target_type, target_value, status FROM release_record " +
                "WHERE app_id = ? ORDER BY id DESC", appId);
    }

    private Map<String, Object> findRelease(long releaseId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, app_id, version_id, batch_no, target_type, target_value, status FROM release_record WHERE id = ?",
                releaseId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** 解析 "released/total" 进度字符串，非法时返回 {0,0}。 */
    static int[] parseProgress(String value) {
        if (value == null) {
            return new int[]{0, 0};
        }
        String[] parts = value.split("/");
        if (parts.length != 2) {
            return new int[]{0, 0};
        }
        try {
            return new int[]{Integer.parseInt(parts[0].trim()), Integer.parseInt(parts[1].trim())};
        } catch (NumberFormatException e) {
            return new int[]{0, 0};
        }
    }
}