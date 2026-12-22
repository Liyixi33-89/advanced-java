package dev.growth.trading.application;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * T-P2：对账脚本。检查订单已支付但无成功支付单、支付成功但订单未支付、预占已过期仍活跃等差异，
 * 写入 recon_diff（唯一键防重复），返回差异条数。
 */
@Service
public class ReconService {
    private final JdbcTemplate jdbc;

    public ReconService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public int reconcile(LocalDate bizDate) {
        int diffs = 0;
        diffs += record("PAID_ORDER_NO_PAYMENT",
                "SELECT o.order_no FROM `order` o LEFT JOIN payment p ON p.order_no = o.order_no AND p.status = 2 " +
                        "WHERE o.status = 20 AND p.pay_no IS NULL");
        diffs += record("PAYMENT_SUCCESS_NOT_PAID",
                "SELECT p.pay_no AS biz_key FROM payment p JOIN `order` o ON o.order_no = p.order_no " +
                        "WHERE p.status = 2 AND o.status <> 20");
        diffs += record("RESERVE_EXPIRED_ACTIVE",
                "SELECT reserve_no AS biz_key FROM stock_reserve WHERE status = 1 AND expire_at < NOW(3)");
        return diffs;
    }

    private int record(String diffType, String query) {
        List<Map<String, Object>> rows = jdbc.queryForList(query);
        int count = 0;
        for (Map<String, Object> row : rows) {
            String key = String.valueOf(row.values().iterator().next());
            jdbc.update("INSERT IGNORE INTO recon_diff(biz_date, diff_type, biz_key, detail) VALUES (CURDATE(),?,?,?)",
                    diffType, key, query);
            count++;
        }
        return count;
    }

    public List<Map<String, Object>> findDiffs() {
        return jdbc.queryForList("SELECT biz_date, diff_type, biz_key FROM recon_diff ORDER BY id");
    }
}