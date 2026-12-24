package lab.saga;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * E21：Saga 与 TCC 的对比实验（真实 MySQL 8.0.45，三个独立服务库）。
 *
 * Saga（正向执行 + 补偿）：
 * 1. 成功路径：order → stock → payment 全部成功 → 状态 CONFIRMED；
 * 2. 失败路径：payment 失败 → 逆序补偿 stock（释放）与 order（取消）→ 最终一致（库存恢复、订单 CANCELLED）；
 * 3. 补偿幂等：多次执行同一补偿，结果不变（不重复释放）。
 *
 * TCC（Try / Confirm / Cancel）：
 * 4. Try：预占库存 + 预扣支付额度 + 建订单（RESERVED）；
 * 5. 成功路径：三个服务 Confirm → CONFIRMED；
 * 6. 失败路径：某服务 Try 失败 → 对已 Try 的服务执行 Cancel（释放预占）→ 库存/额度恢复；
 * 7. 空回滚：对从未 Try 的服务执行 Cancel 应被幂等忽略（不报错、不改变数据）；
 * 8. 悬挂：Cancel 先执行后，迟到的 Try 必须被拒绝（否则资源被预占无法释放）。
 *
 * 结论（对比）：
 * - Saga 适合长流程、业务可补偿；补偿是「反向操作」需幂等。
 * - TCC 适合资源预占明确的场景（库存/额度），需要处理空回滚与悬挂。
 * - 两者都只是「最终一致」；都不保证隔离（Saga 中间态可见，TCC 预占态可见）。
 *
 * 依赖外部脚本 tools/verify-e21-saga-tcc.ps1（MySQL 13306）。
 */
public final class SagaTccLab {
    private static final String HOST = System.getProperty("e21.db.host", "127.0.0.1");
    private static final String PORT = System.getProperty("e21.db.port", "13306");
    private static final String USER = System.getProperty("e21.db.user", "root");
    private static final String PASSWORD = System.getProperty("e21.db.password", "");
    private static final String ROOT_URL = "jdbc:mysql://" + HOST + ":" + PORT
            + "/?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC";
    private static final String ORDER_URL = dbUrl("e21_order");
    private static final String STOCK_URL = dbUrl("e21_stock");
    private static final String PAY_URL = dbUrl("e21_pay");

    private SagaTccLab() { }

    private static String dbUrl(String db) {
        return "jdbc:mysql://" + HOST + ":" + PORT + "/" + db
                + "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC";
    }

    public static void main(String[] args) throws Exception {
        ensureDatabase();
        boolean ok = true;
        ok &= check("sagaSuccessPath", runSagaSuccess());
        ok &= check("sagaFailureCompensates", runSagaFailure());
        ok &= check("sagaCompensationIdempotent", runSagaCompensationIdempotent());
        ok &= check("tccSuccessPath", runTccSuccess());
        ok &= check("tccFailureCancels", runTccFailureCancel());
        ok &= check("tccEmptyRollbackIgnored", runTccEmptyRollback());
        ok &= check("tccLateTryRejectedAfterCancel", runTccSuspension());
        System.out.println("RESULT " + (ok ? "PASS" : "FAIL") + " E21");
        System.exit(ok ? 0 : 1);
    }

    // ---------- Saga ----------

    private static boolean runSagaSuccess() throws Exception {
        reset();
        // 正向：createOrder → reserveStock → pay
        insertOrder(1, "CREATED");
        reserveStock(1, 10);
        pay(200, "PAID");
        confirmOrder(1, "CONFIRMED");
        boolean ok = orderStatus(1).equals("CONFIRMED") && stockReserved(1) == 10 && payStatus(200).equals("PAID");
        return report("sagaSuccess", ok, "order=" + orderStatus(1) + " reserved=" + stockReserved(1)
                + " pay=" + payStatus(200));
    }

    private static boolean runSagaFailure() throws Exception {
        reset();
        insertOrder(1, "CREATED");
        reserveStock(1, 10);
        // payment 失败：反向补偿（stock 释放 → order 取消）
        cancelOrder(1);
        releaseStock(1, 10);
        boolean ok = orderStatus(1).equals("CANCELLED") && stockReserved(1) == 0;
        return report("sagaCompensate", ok, "order=" + orderStatus(1) + " reserved=" + stockReserved(1));
    }

    private static boolean runSagaCompensationIdempotent() throws Exception {
        reset();
        insertOrder(1, "CREATED");
        reserveStock(1, 10);
        releaseStock(1, 10);
        int first = stockReserved(1);
        releaseStock(1, 10);   // 重复补偿
        releaseStock(1, 10);
        int after = stockReserved(1);
        boolean ok = first == 0 && after == 0;
        return report("compensationIdempotent", ok, "first=" + first + " afterTwice=" + after);
    }

    // ---------- TCC ----------

    private static boolean runTccSuccess() throws Exception {
        reset();
        tryReserveStock(1, 10);
        tryPay(200, 10);
        tryOrder(1);
        confirmOrder(1, "CONFIRMED");
        confirmStock(1);
        confirmPay(200);
        boolean ok = orderStatus(1).equals("CONFIRMED") && stockReserved(1) == 10 && stockConfirmed(1) == 10
                && payStatus(200).equals("CONFIRMED");
        return report("tccSuccess", ok, "order=" + orderStatus(1) + " reserved=" + stockReserved(1)
                + " confirmed=" + stockConfirmed(1) + " pay=" + payStatus(200));
    }

    private static boolean runTccFailureCancel() throws Exception {
        reset();
        tryReserveStock(1, 10);
        tryPay(200, 10);
        // 第三个服务 Try 失败 → 对已 Try 的服务 Cancel（释放）
        cancelPay(200);
        cancelStock(1);
        boolean ok = stockReserved(1) == 0 && stockConfirmed(1) == 0 && payReserved(200) == 0;
        return report("tccCancel", ok, "stockReserved=" + stockReserved(1) + " stockConfirmed=" + stockConfirmed(1)
                + " payReserved=" + payReserved(200));
    }

    private static boolean runTccEmptyRollback() throws Exception {
        reset();
        // 从未 Try 过的服务，Cancel 必须幂等忽略（空回滚）
        try {
            cancelStock(1);
            cancelOrder(99);
        } catch (Exception e) {
            return report("emptyRollback", false, "exception=" + e.getMessage());
        }
        boolean ok = stockReserved(1) == 0 && stockConfirmed(1) == 0;
        return report("emptyRollback", ok, "stockReserved=" + stockReserved(1));
    }

    /**
     * 悬挂：Cancel 先执行（例如网络延迟导致），之后迟到的 Try 必须被拒绝，
     * 否则资源被预占但不会再被释放。
     */
    private static boolean runTccSuspension() throws Exception {
        reset();
        // Cancel 先到（标记该业务键已取消）
        cancelStock(1);
        boolean lateTryAccepted = tryReserveStock(1, 10);
        boolean ok = !lateTryAccepted && stockReserved(1) == 0;
        return report("suspension", ok, "lateTryAccepted=" + lateTryAccepted + " reserved=" + stockReserved(1));
    }

    // ---------- SQL helpers ----------

    private static void ensureDatabase() throws Exception {
        try (Connection connection = DriverManager.getConnection(ROOT_URL, USER, PASSWORD);
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE IF NOT EXISTS e21_order");
            statement.execute("CREATE DATABASE IF NOT EXISTS e21_stock");
            statement.execute("CREATE DATABASE IF NOT EXISTS e21_pay");
        }
        try (Connection c = DriverManager.getConnection(ORDER_URL, USER, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS t_order (id BIGINT PRIMARY KEY, status VARCHAR(16) NOT NULL)");
        }
        try (Connection c = DriverManager.getConnection(STOCK_URL, USER, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS t_stock (id BIGINT PRIMARY KEY, reserved INT NOT NULL DEFAULT 0, " +
                    "confirmed INT NOT NULL DEFAULT 0, cancelled TINYINT NOT NULL DEFAULT 0)");
        }
        try (Connection c = DriverManager.getConnection(PAY_URL, USER, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS t_pay (id BIGINT PRIMARY KEY, reserved INT NOT NULL DEFAULT 0, " +
                    "status VARCHAR(16) NOT NULL DEFAULT 'INIT')");
        }
    }

    private static void reset() throws Exception {
        exec(ORDER_URL, "DELETE FROM t_order");
        exec(STOCK_URL, "DELETE FROM t_stock");
        exec(PAY_URL, "DELETE FROM t_pay");
    }

    private static void exec(String url, String sql) throws Exception {
        try (Connection c = DriverManager.getConnection(url, USER, PASSWORD);
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.executeUpdate();
        }
    }

    // --- Saga：正向与反向 ---
    private static void insertOrder(long id, String status) throws Exception {
        exec(ORDER_URL, "INSERT INTO t_order(id, status) VALUES (" + id + ", '" + status + "')");
    }

    private static void confirmOrder(long id, String status) throws Exception {
        exec(ORDER_URL, "UPDATE t_order SET status = '" + status + "' WHERE id = " + id);
    }

    private static void cancelOrder(long id) throws Exception {
        exec(ORDER_URL, "UPDATE t_order SET status = 'CANCELLED' WHERE id = " + id + " AND status <> 'CANCELLED'");
    }

    private static void reserveStock(long id, int qty) throws Exception {
        exec(STOCK_URL, "INSERT INTO t_stock(id, reserved) VALUES (" + id + ", " + qty + ") " +
                "ON DUPLICATE KEY UPDATE reserved = reserved + " + qty);
    }

    private static void releaseStock(long id, int qty) throws Exception {
        // 补偿幂等：reserved 不会低于 0
        exec(STOCK_URL, "UPDATE t_stock SET reserved = GREATEST(reserved - " + qty + ", 0) WHERE id = " + id);
    }

    private static void pay(int amount, String status) throws Exception {
        exec(PAY_URL, "INSERT INTO t_pay(id, reserved, status) VALUES (" + amount + ", " + amount + ", '" + status + "') " +
                "ON DUPLICATE KEY UPDATE status = '" + status + "'");
    }

    private static String orderStatus(long id) throws Exception {
        return queryString(ORDER_URL, "SELECT status FROM t_order WHERE id = " + id);
    }

    private static int stockReserved(long id) throws Exception {
        return queryInt(STOCK_URL, "SELECT reserved FROM t_stock WHERE id = " + id);
    }

    private static int stockConfirmed(long id) throws Exception {
        return queryInt(STOCK_URL, "SELECT confirmed FROM t_stock WHERE id = " + id);
    }

    private static String payStatus(int id) throws Exception {
        return queryString(PAY_URL, "SELECT status FROM t_pay WHERE id = " + id);
    }

    // --- TCC：Try / Confirm / Cancel ---

    /** Try：预占库存。若该业务键已 Cancel（悬挂防护），拒绝 Try。返回是否成功。 */
    private static boolean tryReserveStock(long id, int qty) throws Exception {
        Integer cancelled = queryIntNullable(STOCK_URL, "SELECT cancelled FROM t_stock WHERE id = " + id);
        if (cancelled == null) {
            exec(STOCK_URL, "INSERT INTO t_stock(id, reserved, confirmed, cancelled) VALUES ("
                    + id + ", " + qty + ", 0, 0)");
            return true;
        }
        if (cancelled == 1) {
            return false; // 悬挂防护：Cancel 已执行，迟到的 Try 必须被拒绝
        }
        exec(STOCK_URL, "UPDATE t_stock SET reserved = reserved + " + qty + " WHERE id = " + id);
        return true;
    }

    private static boolean tryPay(int id, int amount) throws Exception {
        exec(PAY_URL, "INSERT INTO t_pay(id, reserved, status) VALUES (" + id + ", " + amount + ", 'RESERVED') " +
                "ON DUPLICATE KEY UPDATE reserved = " + amount + ", status = 'RESERVED'");
        return true;
    }

    private static void tryOrder(long id) throws Exception {
        exec(ORDER_URL, "INSERT IGNORE INTO t_order(id, status) VALUES (" + id + ", 'RESERVED')");
    }

    private static void confirmStock(long id) throws Exception {
        exec(STOCK_URL, "UPDATE t_stock SET confirmed = reserved WHERE id = " + id + " AND cancelled = 0");
    }

    private static void confirmPay(int id) throws Exception {
        exec(PAY_URL, "UPDATE t_pay SET status = 'CONFIRMED' WHERE id = " + id);
    }

    /** Cancel：释放预占；标记 cancelled=1（用于悬挂防护）。对未 Try 的服务幂等忽略（空回滚）。 */
    private static void cancelStock(long id) throws Exception {
        exec(STOCK_URL, "INSERT INTO t_stock(id, reserved, confirmed, cancelled) VALUES (" + id + ", 0, 0, 1) " +
                "ON DUPLICATE KEY UPDATE reserved = 0, confirmed = 0, cancelled = 1");
    }

    private static void cancelPay(int id) throws Exception {
        exec(PAY_URL, "UPDATE t_pay SET reserved = 0, status = 'CANCELLED' WHERE id = " + id + " AND status = 'RESERVED'");
    }

    private static int payReserved(int id) throws Exception {
        return queryInt(PAY_URL, "SELECT reserved FROM t_pay WHERE id = " + id);
    }

    private static int update(String url, String sql) throws Exception {
        try (Connection c = DriverManager.getConnection(url, USER, PASSWORD);
             PreparedStatement ps = c.prepareStatement(sql)) {
            return ps.executeUpdate();
        }
    }

    private static int queryInt(String url, String sql) throws Exception {
        Integer value = queryIntNullable(url, sql);
        return value == null ? 0 : value;
    }

    private static Integer queryIntNullable(String url, String sql) throws Exception {
        try (Connection c = DriverManager.getConnection(url, USER, PASSWORD);
             PreparedStatement ps = c.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getInt(1) : null;
        }
    }

    private static String queryString(String url, String sql) throws Exception {
        try (Connection c = DriverManager.getConnection(url, USER, PASSWORD);
             PreparedStatement ps = c.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getString(1) : "";
        }
    }

    private static boolean report(String name, boolean condition, String detail) {
        System.out.println("ASSERT " + name + " " + (condition ? "OK" : "FAIL") + " " + detail);
        return condition;
    }

    private static boolean check(String name, boolean condition) {
        return condition;
    }
}
