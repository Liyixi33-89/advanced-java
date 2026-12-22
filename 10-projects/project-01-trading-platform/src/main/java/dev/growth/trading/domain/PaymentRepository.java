package dev.growth.trading.domain;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@Repository
public class PaymentRepository {
    private final JdbcTemplate jdbc;

    public PaymentRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(String payNo, String orderNo, String channel, BigDecimal amount) {
        jdbc.update("INSERT INTO payment(pay_no, order_no, channel, amount, status, channel_trade_no) VALUES (?,?,?,?,0,'')",
                payNo, orderNo, channel, amount);
    }

    public Map<String, Object> findByPayNo(String payNo) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT pay_no, order_no, amount, status, channel_trade_no FROM payment WHERE pay_no = ?", payNo);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public int markSuccess(String payNo, String channelTradeNo) {
        return jdbc.update("UPDATE payment SET status = 2, channel_trade_no = ? WHERE pay_no = ? AND status = 0",
                channelTradeNo, payNo);
    }

    public void insertCallbackLog(String payNo, String payload, int result) {
        jdbc.update("INSERT INTO payment_callback_log(pay_no, payload, process_result) VALUES (?,?,?)",
                payNo, payload, result);
    }

    public int countCallbackLogs(String payNo) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM payment_callback_log WHERE pay_no = ?", Integer.class, payNo);
        return count == null ? 0 : count;
    }
}