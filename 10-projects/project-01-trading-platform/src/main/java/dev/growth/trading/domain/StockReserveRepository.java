package dev.growth.trading.domain;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Repository
public class StockReserveRepository {
    private final JdbcTemplate jdbc;

    public StockReserveRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(String reserveNo, String orderNo, long skuId, int quantity, LocalDateTime expireAt) {
        jdbc.update("INSERT INTO stock_reserve(reserve_no, order_no, sku_id, quantity, status, expire_at) VALUES (?,?,?,?,1,?)",
                reserveNo, orderNo, skuId, quantity, Timestamp.valueOf(expireAt));
    }

    public List<Map<String, Object>> findByOrder(String orderNo) {
        return jdbc.queryForList("SELECT reserve_no, sku_id, quantity, status FROM stock_reserve WHERE order_no = ?", orderNo);
    }

    public void markConfirmed(String reserveNo) {
        jdbc.update("UPDATE stock_reserve SET status = 2 WHERE reserve_no = ? AND status = 1", reserveNo);
    }

    public void markReleased(String reserveNo) {
        jdbc.update("UPDATE stock_reserve SET status = 3 WHERE reserve_no = ? AND status = 1", reserveNo);
    }

    public List<Map<String, Object>> findExpired(LocalDateTime now) {
        return jdbc.queryForList("SELECT reserve_no, order_no, sku_id, quantity FROM stock_reserve " +
                        "WHERE status = 1 AND expire_at < ?",
                Timestamp.valueOf(now));
    }
}