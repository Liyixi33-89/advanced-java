package dev.growth.config.domain;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.List;
import java.util.Map;

@Repository
public class ConfigRepository {
    private final JdbcTemplate jdbc;

    public ConfigRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long ensureApp(String tenant, String env, String appName, String namespace) {
        Map<String, Object> existing = findApp(tenant, env, appName, namespace);
        if (existing != null) {
            return ((Number) existing.get("id")).longValue();
        }
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO app(tenant, env, app_name, namespace) VALUES (?,?,?,?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, tenant);
            ps.setString(2, env);
            ps.setString(3, appName);
            ps.setString(4, namespace);
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        if (key != null) {
            return key.longValue();
        }
        Map<String, Object> retry = findApp(tenant, env, appName, namespace);
        if (retry == null) {
            throw new IllegalStateException("failed to create app");
        }
        return ((Number) retry.get("id")).longValue();
    }

    public Map<String, Object> findApp(String tenant, String env, String appName, String namespace) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, tenant, env, app_name, namespace FROM app WHERE tenant=? AND env=? AND app_name=? AND namespace=? " +
                        "AND CAST(tenant AS BINARY) = CAST(? AS BINARY)", tenant, env, appName, namespace, tenant);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public String findAppTenant(long appId) {
        return jdbc.queryForList("SELECT tenant FROM app WHERE id = ?", String.class, appId)
                .stream().findFirst().orElse(null);
    }

    /** 环境隔离：按 app_id 查配置（不同 env 的 app_id 不匹配，天然隔离）。 */
    public List<Map<String, Object>> listItems(long appId) {
        return jdbc.queryForList(
                "SELECT config_key, config_value, value_type, md5, version FROM config_item WHERE app_id=? ORDER BY config_key",
                appId);
    }

    public Map<String, Object> findItem(long appId, String key) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT config_key, config_value, value_type, md5, version FROM config_item WHERE app_id=? AND config_key=?",
                appId, key);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** 写入/更新草稿配置（未发布不生效，存 draft_item）。 */
    public void upsertDraft(long appId, String key, String value, String type, String md5, String operator) {
        jdbc.update("INSERT INTO draft_item(app_id, config_key, config_value, value_type, md5, updated_by) " +
                        "VALUES (?,?,?,?,?,?) ON DUPLICATE KEY UPDATE config_value=VALUES(config_value), " +
                        "value_type=VALUES(value_type), md5=VALUES(md5), updated_by=VALUES(updated_by)",
                appId, key, value, type, md5, operator);
    }

    public List<Map<String, Object>> listDraft(long appId) {
        return jdbc.queryForList(
                "SELECT config_key, config_value, value_type, md5, updated_by FROM draft_item WHERE app_id=? ORDER BY config_key",
                appId);
    }

    public void deleteDraft(long appId, String key) {
        jdbc.update("DELETE FROM draft_item WHERE app_id=? AND config_key=?", appId, key);
    }

    /** 发布：把草稿写入生效表（config_item）。 */
    public void upsertEffective(long appId, String key, String value, String type, String md5, long version) {
        jdbc.update("INSERT INTO config_item(app_id, config_key, config_value, value_type, md5, version) " +
                        "VALUES (?,?,?,?,?,?) ON DUPLICATE KEY UPDATE config_value=VALUES(config_value), " +
                        "value_type=VALUES(value_type), md5=VALUES(md5), version=VALUES(version)",
                appId, key, value, type, md5, version);
    }

    public List<Map<String, Object>> listVersionsWithId(long appId) {
        return jdbc.queryForList(
                "SELECT id, version, status, operator, created_at, published_at FROM config_version WHERE app_id=? ORDER BY version DESC",
                appId);
    }

    public long createVersion(long appId, String status, String operator) {
        Long max = jdbc.queryForObject("SELECT COALESCE(MAX(version),0) FROM config_version WHERE app_id=?",
                Long.class, appId);
        long next = (max == null ? 0 : max) + 1;
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO config_version(app_id, version, status, operator) VALUES (?,?,?,?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, appId);
            ps.setLong(2, next);
            ps.setString(3, status);
            ps.setString(4, operator);
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        return key == null ? -1 : key.longValue();
    }

    public Map<String, Object> findVersion(long appId, long version) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, app_id, version, status, operator, created_at, published_at FROM config_version WHERE app_id=? AND version=?",
                appId, version);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public List<Map<String, Object>> listVersions(long appId) {
        return jdbc.queryForList(
                "SELECT version, status, operator, created_at, published_at FROM config_version WHERE app_id=? ORDER BY version DESC",
                appId);
    }

    public void publishVersion(long versionId) {
        jdbc.update("UPDATE config_version SET status='PUBLISHED', published_at=NOW(3) WHERE id=? AND status='DRAFT'",
                versionId);
    }

    public void insertSnapshot(long versionId, String key, String value, String md5) {
        jdbc.update("INSERT INTO config_snapshot(version_id, config_key, config_value, md5) VALUES (?,?,?,?)",
                versionId, key, value, md5);
    }

    public List<Map<String, Object>> listSnapshot(long versionId) {
        return jdbc.queryForList(
                "SELECT config_key, config_value, md5 FROM config_snapshot WHERE version_id=? ORDER BY config_key",
                versionId);
    }

    public void insertAudit(String tenant, String env, String appName, String action, String target,
                            String beforeVal, String afterVal, String operator) {
        jdbc.update("INSERT INTO audit_log(tenant, env, app_name, action, target, before_val, after_val, operator) " +
                        "VALUES (?,?,?,?,?,?,?,?)",
                tenant, env, appName, action, target, beforeVal, afterVal, operator);
    }

    public List<Map<String, Object>> listAudit(String appName) {
        return jdbc.queryForList("SELECT action, target, before_val, after_val, operator, created_at " +
                "FROM audit_log WHERE app_name=? ORDER BY id", appName);
    }
}
