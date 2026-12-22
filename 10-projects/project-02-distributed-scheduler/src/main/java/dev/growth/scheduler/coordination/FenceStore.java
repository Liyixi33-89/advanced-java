package dev.growth.scheduler.coordination;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * S-P1 存储侧 Fencing：保存每个资源的最新 fence_token，旧任期 token 的写入被条件更新拒绝。
 * 这是「旧 Leader 恢复后不能继续写」的最终防线（不能只靠内存判断）。
 */
@Repository
public class FenceStore {
    private final JdbcTemplate jdbc;

    public FenceStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void initSchemaIfNeeded() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS fence_state (" +
                "name VARCHAR(64) PRIMARY KEY, " +
                "token BIGINT NOT NULL, " +
                "updated_by VARCHAR(64) NOT NULL DEFAULT '', " +
                "updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
    }

    /**
     * 用 fenceToken 认领某资源的写权限：
     * 首次写入（无记录）成功；已有记录时仅当新 token 更大才成功（条件更新），否则返回 0 表示被拒绝。
     */
    public boolean acquire(String name, long fenceToken, String nodeId) {
        initSchemaIfNeeded();
        int updated = jdbc.update("UPDATE fence_state SET token = ?, updated_by = ?, updated_at = NOW(3) " +
                "WHERE name = ? AND token < ?", fenceToken, nodeId, name, fenceToken);
        if (updated == 1) {
            return true;
        }
        Integer exists = jdbc.queryForObject("SELECT COUNT(*) FROM fence_state WHERE name = ?", Integer.class, name);
        if (exists != null && exists > 0) {
            return false;
        }
        try {
            jdbc.update("INSERT INTO fence_state(name, token, updated_by) VALUES (?,?,?)", name, fenceToken, nodeId);
            return true;
        } catch (org.springframework.dao.DuplicateKeyException race) {
            return false;
        }
    }

    public long currentToken(String name) {
        initSchemaIfNeeded();
        Long token = jdbc.query("SELECT token FROM fence_state WHERE name = ?",
                rs -> rs.next() ? rs.getLong(1) : 0L, name);
        return token == null ? 0 : token;
    }

    public boolean isCurrent(String name, long fenceToken) {
        return fenceToken > 0 && currentToken(name) == fenceToken;
    }

    public void clear(String name) {
        initSchemaIfNeeded();
        jdbc.update("DELETE FROM fence_state WHERE name = ?", name);
    }

    public void clearAll() {
        initSchemaIfNeeded();
        jdbc.execute("DELETE FROM fence_state");
    }
}