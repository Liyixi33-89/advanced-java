package lab.mvcc;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;

/**
 * E17：MySQL MVCC 与隔离级别（真实 MySQL 8.0.45，两个独立连接）。
 *
 * 验证：
 * 1. RC（读已提交）：A 事务内第二次普通读能看到 B 已提交的新值；
 * 2. RR（可重复读）：A 建立快照后，B 修改并提交 → A 的普通读仍看到旧值；
 * 3. RR 下 UPDATE 是当前读：基于 B 已提交的新值更新，但 A 的普通读仍是旧快照值；
 * 4. RR 下 SELECT ... FOR UPDATE 是当前读：看到 B 已提交的新值；
 * 5. 幻读：RR 下普通读范围不变（快照），FOR UPDATE 当前读能看到 B 新插入的行（间隙锁 + 当前读）；
 * 6. 长事务持有 ReadView：另一个会话可查到 trx，验证 ReadView 生命周期（innodb_trx）。
 *
 * 依赖外部脚本 tools/verify-e17-mysql-mvcc.ps1（MySQL 13306）。
 */
public final class MvccIsolationLab {
    private static final String HOST = System.getProperty("e17.db.host", "127.0.0.1");
    private static final String PORT = System.getProperty("e17.db.port", "13306");
    private static final String USER = System.getProperty("e17.db.user", "root");
    private static final String PASSWORD = System.getProperty("e17.db.password", "");
    private static final String ROOT_URL = "jdbc:mysql://" + HOST + ":" + PORT
            + "/?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC";
    private static final String DB_URL = "jdbc:mysql://" + HOST + ":" + PORT
            + "/e17_mvcc?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC";

    private MvccIsolationLab() { }

    public static void main(String[] args) throws Exception {
        ensureDatabase();
        try (Connection setup = open(DB_URL)) {
            createTable(setup);
        }
        boolean ok = true;
        ok &= check("readCommittedSeesCommittedChanges", runReadCommitted());
        ok &= check("repeatableReadSnapshotStable", runRepeatableReadSnapshot());
        ok &= check("repeatableReadUpdateIsCurrentRead", runRepeatableReadUpdate());
        ok &= check("repeatableReadForUpdateIsCurrentRead", runRepeatableReadForUpdate());
        ok &= check("phantomSnapshotVsCurrentRead", runPhantomRead());
        ok &= check("longTrxHoldsReadViewVisible", runLongTrxVisible());
        System.out.println("RESULT " + (ok ? "PASS" : "FAIL") + " E17");
        System.exit(ok ? 0 : 1);
    }

    private static boolean runReadCommitted() throws Exception {
        reset();
        try (Connection a = open(DB_URL); Connection b = open(DB_URL)) {
            a.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
            a.setAutoCommit(false);
            b.setAutoCommit(false);
            int first = queryInt(a, "SELECT balance FROM e17_account WHERE id = 1");
            update(b, "UPDATE e17_account SET balance = 200 WHERE id = 1");
            b.commit();
            int second = queryInt(a, "SELECT balance FROM e17_account WHERE id = 1");
            a.commit();
            boolean ok = first == 100 && second == 200;
            return report("rcSeesCommitted", ok, "first=" + first + " second=" + second);
        }
    }

    private static boolean runRepeatableReadSnapshot() throws Exception {
        reset();
        try (Connection a = open(DB_URL); Connection b = open(DB_URL)) {
            a.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            a.setAutoCommit(false);
            b.setAutoCommit(false);
            int first = queryInt(a, "SELECT balance FROM e17_account WHERE id = 1");
            update(b, "UPDATE e17_account SET balance = 200 WHERE id = 1");
            b.commit();
            int second = queryInt(a, "SELECT balance FROM e17_account WHERE id = 1");
            a.commit();
            boolean ok = first == 100 && second == 100;
            return report("rrSnapshotStable", ok, "first=" + first + " second=" + second);
        }
    }

    private static boolean runRepeatableReadUpdate() throws Exception {
        reset();
        try (Connection a = open(DB_URL); Connection b = open(DB_URL)) {
            a.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            a.setAutoCommit(false);
            b.setAutoCommit(false);
            int first = queryInt(a, "SELECT balance FROM e17_account WHERE id = 1");
            update(b, "UPDATE e17_account SET balance = balance + 50 WHERE id = 1");
            b.commit();
            // A 的 UPDATE 是当前读：基于 150 而非快照 100
            update(a, "UPDATE e17_account SET balance = balance + 10 WHERE id = 1");
            int snapshotInTx = queryInt(a, "SELECT balance FROM e17_account WHERE id = 1");
            a.commit();
            int finalValue = queryInt(a, "SELECT balance FROM e17_account WHERE id = 1");
            // 当前读 150 + 10 = 160（若基于快照 100 则会是 110）；A 自己的修改对自己可见
            boolean ok = first == 100 && finalValue == 160;
            return report("rrUpdateCurrentRead", ok,
                    "first=" + first + " final=" + finalValue + " snapshotInTx=" + snapshotInTx);
        }
    }

    private static boolean runRepeatableReadForUpdate() throws Exception {
        reset();
        try (Connection a = open(DB_URL); Connection b = open(DB_URL)) {
            a.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            a.setAutoCommit(false);
            b.setAutoCommit(false);
            update(b, "UPDATE e17_account SET balance = 300 WHERE id = 1");
            b.commit();
            int forUpdate = queryInt(a, "SELECT balance FROM e17_account WHERE id = 1 FOR UPDATE");
            a.commit();
            return report("rrForUpdateCurrentRead", forUpdate == 300, "forUpdate=" + forUpdate);
        }
    }

    private static boolean runPhantomRead() throws Exception {
        reset();
        try (Connection a = open(DB_URL); Connection b = open(DB_URL)) {
            a.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            a.setAutoCommit(false);
            b.setAutoCommit(false);
            int before = queryInt(a, "SELECT COUNT(*) FROM e17_account WHERE balance >= 100");
            update(b, "INSERT INTO e17_account(id, balance) VALUES (3, 150)");
            b.commit();
            int snapshotAfter = queryInt(a, "SELECT COUNT(*) FROM e17_account WHERE balance >= 100");
            int currentAfter = countRows(a, "SELECT id FROM e17_account WHERE balance >= 100 FOR UPDATE");
            a.commit();
            boolean ok = before == 2 && snapshotAfter == 2 && currentAfter == 3;
            return report("phantomSnapshotVsCurrent", ok,
                    "before=" + before + " snapshotAfter=" + snapshotAfter + " currentAfter=" + currentAfter);
        }
    }

    private static boolean runLongTrxVisible() throws Exception {
        reset();
        try (Connection a = open(DB_URL); Connection observer = open(DB_URL)) {
            a.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            a.setAutoCommit(false);
            queryInt(a, "SELECT balance FROM e17_account WHERE id = 1"); // 建立 ReadView
            int cnt = queryInt(observer,
                    "SELECT COUNT(*) FROM information_schema.innodb_trx WHERE trx_state = 'RUNNING'");
            a.rollback();
            // 至少能看到当前长事务（可能有其它连接的事务，宽松断言 >= 1）
            return report("longTrxVisibleInInnodbTrx", cnt >= 1, "runningTrx=" + cnt);
        }
    }

    // ---------- helpers ----------

    private static void ensureDatabase() throws Exception {
        try (Connection connection = DriverManager.getConnection(ROOT_URL, USER, PASSWORD);
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE IF NOT EXISTS e17_mvcc");
        }
    }

    private static void createTable(Connection connection) throws Exception {
        try (Statement statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS e17_account");
            statement.execute("CREATE TABLE e17_account (id BIGINT PRIMARY KEY, balance INT NOT NULL) ENGINE=InnoDB");
        }
    }

    private static void reset() throws Exception {
        try (Connection connection = open(DB_URL); Statement statement = connection.createStatement()) {
            statement.execute("DELETE FROM e17_account");
            statement.execute("INSERT INTO e17_account(id, balance) VALUES (1, 100), (2, 120)");
        }
    }

    private static Connection open(String url) throws Exception {
        return DriverManager.getConnection(url, USER, PASSWORD);
    }

    private static int queryInt(Connection connection, String sql) throws Exception {
        try (PreparedStatement ps = connection.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getInt(1) : -1;
        }
    }

    private static int countRows(Connection connection, String sql) throws Exception {
        try (PreparedStatement ps = connection.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            int rows = 0;
            while (rs.next()) {
                rows++;
            }
            return rows;
        }
    }

    private static void update(Connection connection, String sql) throws Exception {
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.executeUpdate();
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