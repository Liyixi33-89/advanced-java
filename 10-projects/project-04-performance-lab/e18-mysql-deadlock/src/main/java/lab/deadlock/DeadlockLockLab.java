package lab.deadlock;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * E18：MySQL 死锁与锁等待（真实 MySQL 8.0.45）。
 *
 * 验证：
 * 1. 交叉更新同一顺序（A 锁 1→2，B 锁 1→2）不会死锁，第二个事务等待后成功；
 * 2. 交叉更新相反顺序（A 锁 1 再锁 2，B 锁 2 再锁 1）触发 InnoDB 死锁，其中一个被
 *    选中回滚（错误码 1213），另一个成功提交；
 * 3. 锁等待超时：A 持有行锁不提交，B 使用较短 innodb_lock_wait_timeout 等待 → 1205；
 * 4. 唯一索引冲突等待：A 插入未提交，B 插入同一主键 → 等待，A 回滚后 B 成功（非死锁）；
 * 5. 死锁日志：SHOW ENGINE INNODB STATUS 中出现 LATEST DETECTED DEADLOCK（记录证据）。
 *
 * 依赖外部脚本 tools/verify-e18-mysql-deadlock.ps1（MySQL 13306）。
 */
public final class DeadlockLockLab {
    private static final String HOST = System.getProperty("e18.db.host", "127.0.0.1");
    private static final String PORT = System.getProperty("e18.db.port", "13306");
    private static final String USER = System.getProperty("e18.db.user", "root");
    private static final String PASSWORD = System.getProperty("e18.db.password", "");
    private static final String ROOT_URL = "jdbc:mysql://" + HOST + ":" + PORT
            + "/?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC";
    private static final String DB_URL = "jdbc:mysql://" + HOST + ":" + PORT
            + "/e18_deadlock?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC";

    private DeadlockLockLab() { }

    public static void main(String[] args) throws Exception {
        ensureDatabase();
        try (Connection setup = open(DB_URL)) {
            createTable(setup);
        }
        boolean ok = true;
        ok &= check("sameOrderNoDeadlock", runSameOrder());
        ok &= check("oppositeOrderDeadlock", runOppositeOrderDeadlock());
        ok &= check("lockWaitTimeout1205", runLockWaitTimeout());
        ok &= check("uniqueConflictWaitsThenSucceeds", runUniqueConflictWait());
        ok &= check("deadlockRecordedInStatus", runDeadlockLogged());
        System.out.println("RESULT " + (ok ? "PASS" : "FAIL") + " E18");
        System.exit(ok ? 0 : 1);
    }

    /** 顺序一致（都先锁 1 再锁 2）：不会死锁，第二个事务等第一个提交后成功。 */
    private static boolean runSameOrder() throws Exception {
        reset();
        AtomicReference<String> outcome = new AtomicReference<>();
        CountDownLatch start = new CountDownLatch(1);
        Thread a = new Thread(() -> {
            try (Connection c = open(DB_URL)) {
                c.setAutoCommit(false);
                await(start);
                update(c, "UPDATE e18_account SET balance = balance + 10 WHERE id = 1");
                sleep(300);
                update(c, "UPDATE e18_account SET balance = balance + 10 WHERE id = 2");
                c.commit();
            } catch (Exception e) {
                outcome.set("A:" + e.getMessage());
            }
        });
        Thread b = new Thread(() -> {
            try (Connection c = open(DB_URL)) {
                c.setAutoCommit(false);
                await(start);
                sleep(100);
                update(c, "UPDATE e18_account SET balance = balance + 10 WHERE id = 1");
                update(c, "UPDATE e18_account SET balance = balance + 10 WHERE id = 2");
                c.commit();
            } catch (Exception e) {
                outcome.set("B:" + e.getMessage());
            }
        });
        a.start(); b.start(); start.countDown();
        a.join(15_000); b.join(15_000);
        try (Connection c = open(DB_URL)) {
            int s1 = queryInt(c, "SELECT balance FROM e18_account WHERE id = 1");
            int s2 = queryInt(c, "SELECT balance FROM e18_account WHERE id = 2");
            boolean ok = outcome.get() == null && s1 == 120 && s2 == 120;
            return report("sameOrder", ok, "outcome=" + outcome.get() + " s1=" + s1 + " s2=" + s2);
        }
    }

    /** 相反顺序（A: 1→2，B: 2→1）：触发 InnoDB 死锁，一方被回滚（1213）。 */
    private static boolean runOppositeOrderDeadlock() throws Exception {
        reset();
        AtomicReference<String> errA = new AtomicReference<>("");
        AtomicReference<String> errB = new AtomicReference<>("");
        CountDownLatch start = new CountDownLatch(1);
        Thread a = new Thread(() -> {
            try (Connection c = open(DB_URL)) {
                c.setAutoCommit(false);
                await(start);
                update(c, "UPDATE e18_account SET balance = balance + 1 WHERE id = 1");
                sleep(300);
                update(c, "UPDATE e18_account SET balance = balance + 1 WHERE id = 2");
                c.commit();
            } catch (Exception e) {
                errA.set(mysqlCode(e) + ":" + e.getMessage());
            }
        });
        Thread b = new Thread(() -> {
            try (Connection c = open(DB_URL)) {
                c.setAutoCommit(false);
                await(start);
                sleep(100);
                update(c, "UPDATE e18_account SET balance = balance + 1 WHERE id = 2");
                sleep(200);
                update(c, "UPDATE e18_account SET balance = balance + 1 WHERE id = 1");
                c.commit();
            } catch (Exception e) {
                errB.set(mysqlCode(e) + ":" + e.getMessage());
            }
        });
        a.start(); b.start(); start.countDown();
        a.join(20_000); b.join(20_000);
        boolean deadlockA = errA.get().startsWith("1213");
        boolean deadlockB = errB.get().startsWith("1213");
        boolean oneDeadlock = deadlockA ^ deadlockB;
        return report("oppositeOrderDeadlock", oneDeadlock,
                "errA=" + shortMessage(errA.get()) + " errB=" + shortMessage(errB.get()));
    }

    /** 锁等待超时：A 持有行锁 3 秒不提交，B 设置 innodb_lock_wait_timeout=1 → 1205。 */
    private static boolean runLockWaitTimeout() throws Exception {
        reset();
        try (Connection holder = open(DB_URL); Connection waiter = open(DB_URL)) {
            holder.setAutoCommit(false);
            update(holder, "UPDATE e18_account SET balance = balance + 1 WHERE id = 1");
            try (Statement statement = waiter.createStatement()) {
                statement.execute("SET SESSION innodb_lock_wait_timeout = 1");
            }
            long begin = System.currentTimeMillis();
            String code = "";
            try {
                update(waiter, "UPDATE e18_account SET balance = balance + 1 WHERE id = 1");
            } catch (Exception e) {
                code = mysqlCode(e);
            }
            long waited = System.currentTimeMillis() - begin;
            holder.rollback();
            boolean ok = "1205".equals(code) && waited >= 900 && waited < 5000;
            return report("lockWaitTimeout", ok, "code=" + code + " waitedMs=" + waited);
        }
    }

    /** 唯一键冲突等待：A 插入未提交，B 插入同主键 → 阻塞，A 回滚后 B 成功。 */
    private static boolean runUniqueConflictWait() throws Exception {
        reset();
        AtomicReference<String> errB = new AtomicReference<>("");
        CountDownLatch inserted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread a = new Thread(() -> {
            try (Connection c = open(DB_URL)) {
                c.setAutoCommit(false);
                update(c, "INSERT INTO e18_account(id, balance) VALUES (99, 1)");
                inserted.countDown();
                await(release);
                c.rollback();
            } catch (Exception e) {
                errB.set("A:" + e.getMessage());
            }
        });
        Thread b = new Thread(() -> {
            try (Connection c = open(DB_URL)) {
                c.setAutoCommit(false);
                await(inserted);
                update(c, "INSERT INTO e18_account(id, balance) VALUES (99, 2)");
                c.commit();
            } catch (Exception e) {
                errB.set("B:" + mysqlCode(e));
            }
        });
        a.start();
        b.start();
        Thread.sleep(400);
        release.countDown();
        a.join(10_000);
        b.join(10_000);
        try (Connection c = open(DB_URL)) {
            int balance = queryInt(c, "SELECT balance FROM e18_account WHERE id = 99");
            boolean ok = errB.get().isEmpty() && balance == 2;
            return report("uniqueConflictWait", ok, "err=" + errB.get() + " balance=" + balance);
        }
    }

    /** 死锁日志：触发一次死锁后 SHOW ENGINE INNODB STATUS 应包含死锁记录。 */
    private static boolean runDeadlockLogged() throws Exception {
        runOppositeOrderDeadlock();
        try (Connection c = open(DB_URL); Statement statement = c.createStatement();
             ResultSet rs = statement.executeQuery("SHOW ENGINE INNODB STATUS")) {
            if (rs.next()) {
                String status = rs.getString(3);
                boolean logged = status != null && status.contains("LATEST DETECTED DEADLOCK");
                return report("deadlockLogged", logged, "statusLength=" + (status == null ? 0 : status.length()));
            }
            return report("deadlockLogged", false, "no row");
        }
    }

    // ---------- helpers ----------

    private static void ensureDatabase() throws Exception {
        try (Connection connection = DriverManager.getConnection(ROOT_URL, USER, PASSWORD);
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE IF NOT EXISTS e18_deadlock");
        }
    }

    private static void createTable(Connection connection) throws Exception {
        try (Statement statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS e18_account");
            statement.execute("CREATE TABLE e18_account (id BIGINT PRIMARY KEY, balance INT NOT NULL) ENGINE=InnoDB");
        }
    }

    private static void reset() throws Exception {
        try (Connection connection = open(DB_URL); Statement statement = connection.createStatement()) {
            statement.execute("DELETE FROM e18_account");
            statement.execute("INSERT INTO e18_account(id, balance) VALUES (1, 100), (2, 100)");
        }
    }

    private static Connection open(String url) throws Exception {
        return DriverManager.getConnection(url, USER, PASSWORD);
    }

    private static void update(Connection connection, String sql) throws Exception {
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.executeUpdate();
        }
    }

    private static int queryInt(Connection connection, String sql) throws Exception {
        try (PreparedStatement ps = connection.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getInt(1) : -1;
        }
    }

    private static String mysqlCode(Throwable error) {
        Throwable cause = error;
        while (cause != null) {
            if (cause instanceof SQLException sql) {
                return String.valueOf(sql.getErrorCode());
            }
            cause = cause.getCause();
        }
        return "";
    }

    private static String shortMessage(String message) {
        if (message == null || message.isEmpty()) {
            return "<empty>";
        }
        return message.length() > 60 ? message.substring(0, 60) : message;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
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