package dev.growth.trading.domain;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@Repository
public class SkuRepository {
    private final JdbcTemplate jdbc;

    public SkuRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(long productId, long skuId, String skuName, String specJson, BigDecimal price) {
        jdbc.update("INSERT INTO sku(id, product_id, sku_name, spec_json, price, status) VALUES (?,?,?,?,?,1)",
                skuId, productId, skuName, specJson, price);
    }

    public Map<String, Object> findById(long skuId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, product_id, sku_name, spec_json, price, status FROM sku WHERE id = ?", skuId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public void disable(long skuId) {
        jdbc.update("UPDATE sku SET status = 0 WHERE id = ?", skuId);
    }

    public List<Map<String, Object>> list(long cursor, int size) {
        return jdbc.queryForList("SELECT id, sku_name, price, status FROM sku WHERE id > ? AND status = 1 ORDER BY id LIMIT ?",
                cursor, size);
    }
}