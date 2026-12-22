package dev.growth.trading.domain;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;

@Repository
public class IdempotentRepository {
    public static final int PROCESSING = 0;
    public static final int SUCCESS = 1;
    public static final int FAILED = 2;

    private final JdbcTemplate jdbc;

    public IdempotentRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 插入处理中记录；重复键返回 false。 */
    public boolean tryStart(String bizType, String bizKey) {
        try {
            jdbc.update("INSERT INTO idempotent_record(biz_type, biz_key, status) VALUES (?,?,?)",
                    bizType, bizKey, PROCESSING);
            return true;
        } catch (DuplicateKeyException duplicate) {
            return false;
        }
    }

    public Map<String, Object> find(String bizType, String bizKey) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT biz_type, biz_key, status, result_json FROM idempotent_record WHERE biz_type = ? AND biz_key = ?",
                bizType, bizKey);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** 成功过的幂等记录返回首次结果（result_json 存订单号）；不存在或非成功返回 null。 */
    public Map<String, Object> findSuccess(String bizType, String bizKey) {
        Map<String, Object> row = find(bizType, bizKey);
        if (row == null || ((Number) row.get("status")).intValue() != SUCCESS) {
            return null;
        }
        return Map.of("orderNo", String.valueOf(row.get("result_json")));
    }

    public void markSuccess(String bizType, String bizKey, String resultJson) {
        jdbc.update("UPDATE idempotent_record SET status = ?, result_json = ? WHERE biz_type = ? AND biz_key = ?",
                SUCCESS, resultJson, bizType, bizKey);
    }

    public void markFailed(String bizType, String bizKey) {
        jdbc.update("UPDATE idempotent_record SET status = ? WHERE biz_type = ? AND biz_key = ?",
                FAILED, bizType, bizKey);
    }
}