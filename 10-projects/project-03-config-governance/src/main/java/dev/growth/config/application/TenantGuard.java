package dev.growth.config.application;

import dev.growth.config.common.BizException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/** Authorizes the authenticated account against membership of exactly one tenant. */
@Service
public class TenantGuard {
    private final JdbcTemplate jdbc;

    public TenantGuard(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void requireWrite(String tenant, String actor) {
        requireRole(tenant, actor, List.of("OWNER", "ADMIN"));
    }

    public void requireRead(String tenant, String actor) {
        requireRole(tenant, actor, List.of("OWNER", "ADMIN", "VIEWER"));
    }

    private void requireRole(String tenant, String actor, List<String> allowed) {
        List<String> roles = jdbc.queryForList(
                "SELECT role FROM tenant_member WHERE tenant = ? AND operator = ? " +
                        "AND CAST(tenant AS BINARY) = CAST(? AS BINARY) " +
                        "AND CAST(operator AS BINARY) = CAST(? AS BINARY)",
                String.class, tenant, actor, tenant, actor);
        if (roles.stream().noneMatch(allowed::contains)) {
            throw new BizException("2003", "无权访问该租户资源");
        }
    }

    public void grant(String tenant, String actor, String member, String role) {
        requireWrite(tenant, actor);
        if (member == null || !member.matches("[a-z0-9][a-z0-9_-]{0,63}")
                || !("OWNER".equals(role) || "VIEWER".equals(role))) {
            throw new IllegalArgumentException("成员账号或租户角色无效；只允许 OWNER/VIEWER");
        }
        try {
            jdbc.update("INSERT INTO tenant_member(tenant, operator, role) VALUES (?,?,?)", tenant, member, role);
        } catch (DuplicateKeyException ex) {
            throw new BizException("2002", "该租户成员已存在");
        }
    }

    public List<Map<String, Object>> members(String tenant, String actor) {
        requireWrite(tenant, actor);
        return jdbc.queryForList("SELECT tenant, operator, role FROM tenant_member " +
                "WHERE tenant = ? AND CAST(tenant AS BINARY) = CAST(? AS BINARY) ORDER BY operator", tenant, tenant);
    }
}
