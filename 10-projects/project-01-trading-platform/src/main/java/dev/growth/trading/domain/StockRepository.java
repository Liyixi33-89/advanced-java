package dev.growth.trading.domain;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class StockRepository {
    private final JdbcTemplate jdbc;

    public StockRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public int available(long skuId) {
        Integer value = jdbc.queryForObject("SELECT available FROM stock WHERE sku_id = ?", Integer.class, skuId);
        return value == null ? 0 : value;
    }

    public int locked(long skuId) {
        Integer value = jdbc.queryForObject("SELECT locked FROM stock WHERE sku_id = ?", Integer.class, skuId);
        return value == null ? 0 : value;
    }

    /** 条件更新：available >= quantity 时才扣减；影响行数 0 表示库存不足。 */
    public boolean tryLock(long skuId, int quantity) {
        int rows = jdbc.update(
                "UPDATE stock SET available = available - ?, locked = locked + ?, version = version + 1 " +
                        "WHERE sku_id = ? AND available >= ?",
                quantity, quantity, skuId, quantity);
        return rows == 1;
    }

    public boolean confirm(long skuId, int quantity) {
        int rows = jdbc.update(
                "UPDATE stock SET locked = locked - ? WHERE sku_id = ? AND locked >= ?",
                quantity, skuId, quantity);
        return rows == 1;
    }

    public boolean release(long skuId, int quantity) {
        int rows = jdbc.update(
                "UPDATE stock SET available = available + ?, locked = locked - ?, version = version + 1 " +
                        "WHERE sku_id = ? AND locked >= ?",
                quantity, quantity, skuId, quantity);
        return rows == 1;
    }

    public void ensureStock(long skuId, int available) {
        jdbc.update("INSERT INTO stock(sku_id, available, locked, version) VALUES (?, ?, 0, 0) " +
                "ON DUPLICATE KEY UPDATE available = VALUES(available), locked = 0, version = 0", skuId, available);
    }
}