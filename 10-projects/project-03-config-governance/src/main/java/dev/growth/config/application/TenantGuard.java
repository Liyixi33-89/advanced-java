package dev.growth.config.application;

import dev.growth.config.common.BizException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/**
 * C-P2 最小多租户与权限：
 * - 环境隔离：按 app_id（tenant+env+appName+namespace）天然隔离；跨环境/跨租户的 app 不存在 → 404；
 * - 权限：写操作（save/publish/rollback/gray/batch）必须带 operator 且 operator 必须属于该租户授权列表；
 *   ADMIN 可管理所有租户；USER 只能管理自己 tenant（tenant_member 表）。
 * - 审计：写操作均写 audit_log（含 operator/tenant/env）。
 */
@Service
public class TenantGuard {
    private final JdbcTemplate jdbc;
    private final boolean enforce;

    public TenantGuard(JdbcTemplate jdbc,
                       @org.springframework.beans.factory.annotation.Value("${config.tenant.enforce:false}")
                       boolean enforce) {
        this.jdbc = jdbc;
        this.enforce = enforce;
    }

    public boolean isEnforce() {
        return enforce;
    }

    public void ensureSchema() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS tenant_member (" +
                "id BIGINT PRIMARY KEY AUTO_INCREMENT, " +
                "tenant VARCHAR(64) NOT NULL, " +
                "operator VARCHAR(64) NOT NULL, " +
                "role VARCHAR(16) NOT NULL COMMENT 'ADMIN/OWNER/VIEWER', " +
                "UNIQUE KEY uk_tenant_operator (tenant, operator)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
    }

    /** 授权：把 operator 加入 tenant 成员（role=OWNER/ADMIN）。 */
    public void grant(String tenant, String operator, String role) {
        ensureSchema();
        jdbc.update("INSERT INTO tenant_member(tenant, operator, role) VALUES (?,?,?) " +
                "ON DUPLICATE KEY UPDATE role = VALUES(role)", tenant, operator, role);
    }

    /** 写操作用户必须有该 tenant 的 OWNER 或 ADMIN 角色；否则 2003 Forbidden。 */
    public void requireWrite(String tenant, String operator) {
        if (!enforce) {
            return;
        }
        ensureSchema();
        if (operator == null || operator.isBlank()) {
            throw new BizException("2003", "写操作必须携带 operator");
        }
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM tenant_member WHERE operator = ? AND (tenant = ? OR role = 'ADMIN') " +
                        "AND role IN ('OWNER','ADMIN')", Integer.class, operator, tenant);
        if (count == null || count == 0) {
            throw new BizException("2003", "operator 无权写该租户配置: " + operator);
        }
    }

    public void requireRead(String tenant, String operator) {
        if (!enforce) {
            return;
        }
        ensureSchema();
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM tenant_member WHERE operator = ? AND tenant = ?", Integer.class,
                operator == null ? "" : operator, tenant);
        if (count == null || count == 0) {
            throw new BizException("2003", "operator 无权读该租户配置: " + operator);
        }
    }

    public List<Map<String, Object>> members(String tenant) {
        ensureSchema();
        return jdbc.queryForList("SELECT tenant, operator, role FROM tenant_member WHERE tenant = ? ORDER BY operator", tenant);
    }

    public void revokeAll() {
        ensureSchema();
        jdbc.execute("DELETE FROM tenant_member");
    }
}