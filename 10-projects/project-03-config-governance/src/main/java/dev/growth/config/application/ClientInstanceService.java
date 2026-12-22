package dev.growth.config.application;

import dev.growth.config.common.BizException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * C-P2 客户端实例上报与生效验证：
 * - 客户端定期上报 clientId / ip / currentVersion；
 * - 服务端可查询各客户端当前版本分布，验证灰度/分批是否真正生效；
 * - 结合 client_instance.current_version 做一致性检查（滞后客户端清单）。
 */
@Service
public class ClientInstanceService {
    private final JdbcTemplate jdbc;

    public ClientInstanceService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 客户端上报（幂等 upsert）。 */
    @Transactional
    public void report(long appId, String clientId, String ip, long currentVersion) {
        if (clientId == null || clientId.isBlank()) {
            throw new BizException("1001", "clientId required");
        }
        jdbc.update("INSERT INTO client_instance(app_id, client_id, ip, current_version, last_poll_at, status) " +
                        "VALUES (?,?,?,?,NOW(3),1) ON DUPLICATE KEY UPDATE ip=VALUES(ip), " +
                        "current_version=VALUES(current_version), last_poll_at=NOW(3), status=1",
                appId, clientId, ip == null ? "" : ip, currentVersion);
    }

    /** 版本分布：version → 实例数（验证灰度/分批生效范围）。 */
    public Map<Long, Integer> versionDistribution(long appId) {
        Map<Long, Integer> out = new java.util.TreeMap<>();
        for (Map<String, Object> row : jdbc.queryForList(
                "SELECT current_version, COUNT(*) AS cnt FROM client_instance WHERE app_id = ? AND status = 1 " +
                        "GROUP BY current_version", appId)) {
            out.put(((Number) row.get("current_version")).longValue(), ((Number) row.get("cnt")).intValue());
        }
        return out;
    }

    /** 滞后客户端：current_version < expectedVersion。 */
    public List<Map<String, Object>> staleClients(long appId, long expectedVersion) {
        return jdbc.queryForList("SELECT client_id, ip, current_version, last_poll_at FROM client_instance " +
                "WHERE app_id = ? AND current_version < ? ORDER BY current_version", appId, expectedVersion);
    }

    /** 生效验证：多少实例已达到目标版本。 */
    public Map<String, Object> verifyEffective(long appId, long targetVersion) {
        Integer total = jdbc.queryForObject(
                "SELECT COUNT(*) FROM client_instance WHERE app_id = ? AND status = 1", Integer.class, appId);
        Integer onTarget = jdbc.queryForObject(
                "SELECT COUNT(*) FROM client_instance WHERE app_id = ? AND status = 1 AND current_version = ?",
                Integer.class, appId, targetVersion);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("targetVersion", targetVersion);
        out.put("totalClients", total == null ? 0 : total);
        out.put("onTargetClients", onTarget == null ? 0 : onTarget);
        out.put("distribution", versionDistribution(appId));
        out.put("effective", total != null && total > 0 && onTarget != null && onTarget.equals(total));
        return out;
    }

    public List<Map<String, Object>> list(long appId) {
        return jdbc.queryForList("SELECT client_id, ip, current_version, last_poll_at, status " +
                "FROM client_instance WHERE app_id = ? ORDER BY client_id", appId);
    }
}