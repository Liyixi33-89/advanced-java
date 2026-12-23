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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * C-P1 灰度/分批发布（最小实现）：
 * - 目标类型：ALL（全量）/ RATIO（按 clientId 稳定哈希比例）/ IP / TAG（按标签值匹配）
 * - 灰度版本来自已发布版本的不可变快照；
 * - 客户端拉取时按规则解析命中灰度版本还是最新生效版本；
 * - 自动回滚：关闭灰度记录（AUTO_ROLLBACK），客户端回到最新生效版本。
 */
@Service
public class GrayReleaseService {
    private final ConfigRepository repository;
    private final JdbcTemplate jdbc;

    public GrayReleaseService(ConfigRepository repository, JdbcTemplate jdbc) {
        this.repository = repository;
        this.jdbc = jdbc;
    }

    /** 创建灰度发布记录，返回 releaseId。 */
    @Transactional
    public long createGray(long appId, long version, String targetType, String targetValue, String operator) {
        Map<String, Object> v = repository.findVersion(appId, version);
        if (v == null) {
            throw new BizException("2001", "灰度版本不存在");
        }
        if (!"PUBLISHED".equals(String.valueOf(v.get("status")))) {
            throw new BizException("2002", "只能对已发布版本灰度");
        }
        String type = targetType == null || targetType.isBlank() ? "ALL" : targetType.toUpperCase();
        if (!List.of("ALL", "RATIO", "IP", "TAG").contains(type)) {
            throw new BizException("1001", "不支持的灰度目标类型: " + type);
        }
        if ("RATIO".equals(type)) {
            try {
                int ratio = Integer.parseInt(targetValue == null ? "" : targetValue.trim());
                if (ratio < 0 || ratio > 100) {
                    throw new BizException("1001", "RATIO 必须在 0~100 之间");
                }
            } catch (NumberFormatException e) {
                throw new BizException("1001", "RATIO 目标值必须是整数百分比");
            }
        }
        long versionId = ((Number) v.get("id")).longValue();
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO release_record(app_id, version_id, batch_no, target_type, target_value, status) " +
                            "VALUES (?,?,1,?,?,'RELEASING')", Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, appId);
            ps.setLong(2, versionId);
            ps.setString(3, type);
            ps.setString(4, targetValue == null ? "" : targetValue);
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        Map<String, Object> app = jdbc.queryForMap("SELECT tenant, env, app_name FROM app WHERE id = ?", appId);
        repository.insertAudit((String) app.get("tenant"), (String) app.get("env"), (String) app.get("app_name"), "GRAY_RELEASE",
                "v" + version + ":" + type + ":" + targetValue, null, null,
                operator == null ? "anonymous" : operator);
        return key == null ? -1 : key.longValue();
    }

    /** 客户端是否命中当前活跃灰度记录；命中返回其版本号，否则 null。 */
    public Long resolveGrayVersion(long appId, String clientId, String ip, Map<String, String> labels) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT rr.id, rr.target_type, rr.target_value, cv.version " +
                        "FROM release_record rr JOIN config_version cv ON cv.id = rr.version_id " +
                        "WHERE rr.app_id = ? AND rr.status = 'RELEASING' ORDER BY rr.id DESC",
                appId);
        for (Map<String, Object> row : rows) {
            String type = String.valueOf(row.get("target_type"));
            String value = String.valueOf(row.get("target_value"));
            boolean hit = switch (type) {
                case "ALL" -> true;
                case "RATIO" -> ratioHit(clientId, value);
                case "IP" -> ip != null && ip.equals(value);
                case "TAG" -> labels != null && value != null && labels.containsValue(value);
                default -> false;
            };
            if (hit) {
                return ((Number) row.get("version")).longValue();
            }
        }
        return null;
    }

    /** 稳定哈希：同一 clientId 的命中结果一致（RATIO 0~100）。 */
    public static boolean ratioHit(String clientId, String ratioText) {
        int ratio;
        try {
            ratio = Integer.parseInt(ratioText.trim());
        } catch (RuntimeException e) {
            return false;
        }
        if (ratio <= 0) {
            return false;
        }
        if (ratio >= 100) {
            return true;
        }
        String key = clientId == null ? "" : clientId;
        int hash = 0;
        for (int i = 0; i < key.length(); i++) {
            hash = 31 * hash + key.charAt(i);
        }
        int bucket = Math.floorMod(hash, 100);
        return bucket < ratio;
    }

    /** 关闭活跃灰度（自动回滚到最新生效版本）。 */
    @Transactional
    public int closeGray(long appId) {
        return jdbc.update("UPDATE release_record SET status = 'AUTO_ROLLBACK' " +
                "WHERE app_id = ? AND status = 'RELEASING'", appId);
    }

    public List<Map<String, Object>> listReleases(long appId) {
        return jdbc.queryForList("SELECT id, app_id, version_id, target_type, target_value, status " +
                "FROM release_record WHERE app_id = ? ORDER BY id DESC", appId);
    }

    /** 按版本号取快照内容。 */
    public Map<String, Object> snapshotOfVersion(long appId, long version) {
        Map<String, Object> v = repository.findVersion(appId, version);
        if (v == null) {
            return null;
        }
        Map<String, String> values = new LinkedHashMap<>();
        Map<String, String> md5s = new LinkedHashMap<>();
        for (Map<String, Object> row : repository.listSnapshot(((Number) v.get("id")).longValue())) {
            values.put(String.valueOf(row.get("config_key")), String.valueOf(row.get("config_value")));
            md5s.put(String.valueOf(row.get("config_key")), String.valueOf(row.get("md5")));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("version", version);
        out.put("values", values);
        out.put("md5", md5s);
        return out;
    }
}
