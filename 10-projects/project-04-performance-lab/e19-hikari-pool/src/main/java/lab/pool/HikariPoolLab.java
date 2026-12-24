package lab.pool;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * E19：HikariCP 连接池耗尽与恢复（真实 MySQL 8.0.45 + HikariCP 5.0.1）。
 *
 * 验证：
 * 1. maximumPoolSize=2：同时取 2 个连接后，第 3 个连接在 connectionTimeout 内拿不到 → SQLTransientConnectionException；
 * 2. 连接归还后（close），池恢复可用，第 3 个请求成功；
 * 3. 泄漏连接不归还 → 后续请求全部超时（连接池耗尽）；
 * 4. 泄漏连接被归还后 → 池恢复；
 * 5. 连接被借出后 HikariPoolMXBean 的 active/idle/total 符合预期。
 *
 * 依赖外部脚本 tools/verify-e16-spring-tx.ps1 的 classpath 或 tools/verify-e19-hikari.ps1。
 */
public final class HikariPoolLab {
    private static final String HOST = System.getProperty("e19.db.host", "127.0.0.1");
    private static final String PORT = System.getProperty("e19.db.port", "13306");
    private static final String USER = System.getProperty("e19.db.user", "root");
    private static final String PASSWORD = System.getProperty("e19.db.password", "");
    private static final String ROOT_URL = "jdbc:mysql://" + HOST + ":" + PORT
            + "/?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC";
    private static final String DB_URL = "jdbc:mysql://" + HOST + ":" + PORT
            + "/e19_pool?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC";

    private HikariPoolLab() { }

    public static void main(String[] args) throws Exception {
        ensureDatabase();
        boolean ok = true;
        ok &= check("thirdConnectionTimesOutAtMaxPoolSize", runExhaustAndTimeOut());
        ok &= check("poolRecoversAfterReturn", runRecoverAfterReturn());
        ok &= check("leakedConnectionExhaustsPool", runLeakExhausts());
        ok &= check("leakReturnedRecoversPool", runLeakRecovery());
        ok &= check("poolMxBeanCountsMatch", runMxBeanCheck());
        System.out.println("RESULT " + (ok ? "PASS" : "FAIL") + " E19");
        System.exit(ok ? 0 : 1);
    }

    private static boolean runExhaustAndTimeOut() throws Exception {
        try (HikariDataSource pool = newPool(2, 800)) {
            Connection c1 = pool.getConnection();
            Connection c2 = pool.getConnection();
            String code = "";
            long begin = System.currentTimeMillis();
            try {
                Connection c3 = pool.getConnection(); // 超时
                c3.close();
            } catch (Exception e) {
                code = e.getClass().getSimpleName() + ":" + e.getMessage();
            }
            long elapsed = System.currentTimeMillis() - begin;
            c1.close();
            c2.close();
            boolean ok = code.startsWith("SQLTransientConnectionException") && elapsed >= 600;
            return report("exhaustTimeout", ok, "code=" + shortText(code) + " elapsedMs=" + elapsed);
        }
    }

    private static boolean runRecoverAfterReturn() throws Exception {
        try (HikariDataSource pool = newPool(2, 800)) {
            Connection c1 = pool.getConnection();
            Connection c2 = pool.getConnection();
            c1.close();
            // 归还后释放出一个位置
            Connection c3 = pool.getConnection();
            boolean ok = c3 != null && !c3.isClosed();
            c3.close();
            c2.close();
            return report("recoverAfterReturn", ok, "c3=" + (c3 != null));
        }
    }

    private static boolean runLeakExhausts() throws Exception {
        try (HikariDataSource pool = newPool(2, 500)) {
            // 模拟泄漏：借出后不归还
            Connection leaked1 = pool.getConnection();
            Connection leaked2 = pool.getConnection();
            AtomicInteger failed = new AtomicInteger();
            ExecutorService executor = Executors.newFixedThreadPool(2);
            CountDownLatch latch = new CountDownLatch(2);
            for (int i = 0; i < 2; i++) {
                executor.submit(() -> {
                    try (Connection ignored = pool.getConnection()) {
                        // 正常场景不会到这里
                    } catch (Exception e) {
                        failed.incrementAndGet();
                    } finally {
                        latch.countDown();
                    }
                });
            }
            latch.await(5, TimeUnit.SECONDS);
            executor.shutdownNow();
            leaked1.close();
            leaked2.close();
            boolean ok = failed.get() == 2;
            return report("leakExhausts", ok, "failedRequests=" + failed.get());
        }
    }

    private static boolean runLeakRecovery() throws Exception {
        try (HikariDataSource pool = newPool(2, 500)) {
            Connection leaked = pool.getConnection();
            // 池满（max=2）：再借一个可以成功（此时 2 个 active）
            Connection second = pool.getConnection();
            boolean thirdFailed;
            try (Connection ignored = pool.getConnection()) {
                thirdFailed = false;
            } catch (Exception e) {
                thirdFailed = true;
            }
            leaked.close();
            // 归还一个后池恢复可用
            Connection fourth = pool.getConnection();
            boolean ok = thirdFailed && second != null && fourth != null;
            second.close();
            fourth.close();
            return report("leakRecovery", ok, "thirdFailed=" + thirdFailed);
        }
    }

    private static boolean runMxBeanCheck() throws Exception {
        try (HikariDataSource pool = newPool(3, 800)) {
            var mx = pool.getHikariPoolMXBean();
            Connection c = pool.getConnection();
            int total = mx.getTotalConnections();
            int active = mx.getActiveConnections();
            int idle = mx.getIdleConnections();
            c.close();
            int activeAfter = mx.getActiveConnections();
            // minimumIdle=0 时池按需创建：借出后 total>=1、active>=1，归还后 active 减少
            boolean ok = total >= 1 && active >= 1 && idle >= 0 && activeAfter < active;
            return report("mxBeanCounts", ok,
                    "total=" + total + " active=" + active + " idle=" + idle
                            + " activeAfterClose=" + activeAfter);
        }
    }

    private static HikariDataSource newPool(int maxPoolSize, long connectionTimeoutMs) {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(DB_URL);
        config.setUsername(USER);
        config.setPassword(PASSWORD);
        config.setMaximumPoolSize(maxPoolSize);
        config.setMinimumIdle(0);
        config.setConnectionTimeout(connectionTimeoutMs);
        config.setPoolName("e19-pool");
        return new HikariDataSource(config);
    }

    private static void ensureDatabase() throws Exception {
        try (Connection connection = java.sql.DriverManager.getConnection(ROOT_URL, USER, PASSWORD);
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE IF NOT EXISTS e19_pool");
        }
    }

    private static String shortText(String text) {
        return text == null ? "" : (text.length() > 70 ? text.substring(0, 70) : text);
    }

    private static boolean report(String name, boolean condition, String detail) {
        System.out.println("ASSERT " + name + " " + (condition ? "OK" : "FAIL") + " " + detail);
        return condition;
    }

    private static boolean check(String name, boolean condition) {
        return condition;
    }
}