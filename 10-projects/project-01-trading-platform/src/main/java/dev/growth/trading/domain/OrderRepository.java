package dev.growth.trading.domain;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Repository
public class OrderRepository {
    private final JdbcTemplate jdbc;

    public OrderRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(String orderNo, long userId, BigDecimal amount, LocalDateTime payDeadline) {
        jdbc.update("INSERT INTO `order`(order_no, user_id, pay_amount, status, pay_deadline, version) VALUES (?,?,?,?,?,0)",
                orderNo, userId, amount, OrderStatus.CREATED.code(), Timestamp.valueOf(payDeadline));
    }

    public void insertItem(String orderNo, long skuId, String skuName, String specJson,
                           BigDecimal unitPrice, int quantity) {
        jdbc.update("INSERT INTO order_item(order_no, sku_id, sku_name, spec_json, unit_price, quantity, amount) " +
                        "VALUES (?,?,?,?,?,?,?)",
                orderNo, skuId, skuName, specJson, unitPrice, quantity, unitPrice.multiply(BigDecimal.valueOf(quantity)));
    }

    public Map<String, Object> findByOrderNo(String orderNo) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT order_no, user_id, pay_amount, status, pay_deadline, version FROM `order` WHERE order_no = ?", orderNo);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public int markPaid(String orderNo) {
        // 幂等前置：只允许 CREATED -> PAID，重复回调影响 0 行
        return jdbc.update("UPDATE `order` SET status = ?, version = version + 1 WHERE order_no = ? AND status = ?",
                OrderStatus.PAID.code(), orderNo, OrderStatus.CREATED.code());
    }

    public int markCancelled(String orderNo) {
        return jdbc.update("UPDATE `order` SET status = ?, version = version + 1 WHERE order_no = ? AND status = ?",
                OrderStatus.CANCELLED.code(), orderNo, OrderStatus.CREATED.code());
    }

    public List<Map<String, Object>> pageByUser(long userId, Long cursor, int size) {
        if (cursor == null) {
            return jdbc.queryForList(
                    "SELECT id, order_no, pay_amount, status, created_at FROM `order` " +
                            "WHERE user_id = ? ORDER BY id DESC LIMIT ?", userId, size + 1);
        }
        return jdbc.queryForList(
                "SELECT id, order_no, pay_amount, status, created_at FROM `order` " +
                        "WHERE user_id = ? AND id < ? ORDER BY id DESC LIMIT ?", userId, cursor, size + 1);
    }

    public List<Map<String, Object>> findCreatedExpired(LocalDateTime now) {
        return jdbc.queryForList("SELECT order_no FROM `order` WHERE status = ? AND pay_deadline < ?",
                OrderStatus.CREATED.code(), Timestamp.valueOf(now));
    }
}