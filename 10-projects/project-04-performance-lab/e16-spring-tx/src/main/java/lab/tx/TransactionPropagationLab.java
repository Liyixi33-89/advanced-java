package lab.tx;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.aop.support.AopUtils;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.UnexpectedRollbackException;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;

/**
 * E16：Spring 事务传播与事务失效（真实 MySQL 8.0.45 + Spring 6.1.6 代理）。
 *
 * 验证：
 * 1. REQUIRED 加入外层事务：外层回滚 → 内层数据一起回滚；
 * 2. REQUIRES_NEW 独立事务：外层回滚 → 内层已提交数据保留；
 * 3. 内层 REQUIRED 抛异常被外层 catch：外层提交时抛 UnexpectedRollbackException，全部回滚；
 * 4. NESTED 保存点：内层异常被外层 catch → 只回滚保存点，外层提交成功；
 * 5. 受检异常默认不回滚：内层抛 Exception 且外层未配置 rollbackFor → 提交成功；
 * 6. rollbackFor=Exception.class：受检异常也回滚；
 * 7. 自调用失效：同类 this.method() 绕过代理 → 内层无事务 → 异常不回滚；
 * 8. private 方法上的 @Transactional 失效 → 异常不回滚；
 * 9. 无外层事务时 @Transactional 方法自身是事务边界 → 抛异常回滚；
 * 10. 代理检查：OuterService / SelfService 确实被 Spring 代理。
 *
 * 依赖外部脚本 tools/verify-e16-spring-tx.ps1（启动临时 MySQL 13306 + 构造 classpath）。
 * 不伪造结果，失败断言即非零退出。
 */
public final class TransactionPropagationLab {
    private static final String URL = System.getProperty("e16.db.url",
            "jdbc:mysql://127.0.0.1:13306/e16_tx?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC");
    private static final String USER = System.getProperty("e16.db.user", "root");
    private static final String PASSWORD = System.getProperty("e16.db.password", "");
    private static final String ROOT_URL = System.getProperty("e16.db.root-url",
            "jdbc:mysql://127.0.0.1:13306/?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC");

    private TransactionPropagationLab() { }

    public static void main(String[] args) throws Exception {
        quietLogging();
        ensureDatabase();

        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext(TxConfig.class)) {
            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            createTable(jdbc);

            OuterService outer = ctx.getBean(OuterService.class);
            InnerService inner = ctx.getBean(InnerService.class);
            SelfService self = ctx.getBean(SelfService.class);
            PrivateService priv = ctx.getBean(PrivateService.class);
            CallerService caller = ctx.getBean(CallerService.class);

            boolean ok = check("proxyApplied", AopUtils.isAopProxy(outer) && AopUtils.isAopProxy(self),
                    "outerProxy=" + AopUtils.isAopProxy(outer) + " selfProxy=" + AopUtils.isAopProxy(self));

            reset(jdbc);
            try {
                outer.requiredJoinOuterRollback();
            } catch (IllegalStateException expected) {
                // 外层抛异常
            }
            ok &= check("requiredJoinsOuterRollback", !exists(jdbc, "outer-req") && !exists(jdbc, "inner-req"),
                    "outer=" + exists(jdbc, "outer-req") + " inner=" + exists(jdbc, "inner-req"));

            reset(jdbc);
            try {
                outer.requiresNewSurvivesOuterRollback();
            } catch (IllegalStateException expected) {
                // 外层抛异常
            }
            ok &= check("requiresNewSurvivesOuterRollback",
                    !exists(jdbc, "outer-rn") && exists(jdbc, "inner-rn"),
                    "outer=" + exists(jdbc, "outer-rn") + " inner=" + exists(jdbc, "inner-rn"));

            reset(jdbc);
            boolean unexpected = false;
            try {
                outer.catchInnerRequiredException();
            } catch (UnexpectedRollbackException e) {
                unexpected = true;
            }
            ok &= check("catchInnerRollbackOnlyThrowsOnCommit",
                    unexpected && !exists(jdbc, "outer-catch") && !exists(jdbc, "inner-catch")
                            && !exists(jdbc, "outer-after-catch"),
                    "unexpectedRollback=" + unexpected + " outer=" + exists(jdbc, "outer-catch")
                            + " inner=" + exists(jdbc, "inner-catch")
                            + " after=" + exists(jdbc, "outer-after-catch"));

            reset(jdbc);
            outer.nestedExceptionSwallowed();
            ok &= check("nestedSavepointRollsBackOnlyNested",
                    exists(jdbc, "outer-nested") && !exists(jdbc, "inner-nested")
                            && exists(jdbc, "outer-after-nested"),
                    "outer=" + exists(jdbc, "outer-nested") + " nested=" + exists(jdbc, "inner-nested")
                            + " after=" + exists(jdbc, "outer-after-nested"));

            reset(jdbc);
            try {
                outer.checkedExceptionCommits();
            } catch (Exception e) {
                // 受检异常被抛出但不应回滚
            }
            ok &= check("checkedExceptionCommitsByDefault",
                    exists(jdbc, "outer-checked") && exists(jdbc, "inner-checked"),
                    "outer=" + exists(jdbc, "outer-checked") + " inner=" + exists(jdbc, "inner-checked"));

            reset(jdbc);
            try {
                outer.checkedExceptionRollbackFor();
            } catch (Exception e) {
                // 可能抛 UnexpectedRollbackException
            }
            ok &= check("rollbackForRollsBackChecked", !exists(jdbc, "outer-checked-rf")
                            && !exists(jdbc, "inner-checked-rf"),
                    "outer=" + exists(jdbc, "outer-checked-rf") + " inner=" + exists(jdbc, "inner-checked-rf"));

            reset(jdbc);
            try {
                self.callOwnTransactionalMethod("self-call");
            } catch (IllegalStateException expected) {
                // 自调用内部抛异常
            }
            boolean directRolledBack;
            try {
                self.txInsertThenThrow("self-direct");
                directRolledBack = exists(jdbc, "self-direct");
            } catch (IllegalStateException expected) {
                directRolledBack = exists(jdbc, "self-direct");
            }
            ok &= check("selfInvocationBypassesProxy",
                    exists(jdbc, "self-call") && !directRolledBack,
                    "selfCallRow=" + exists(jdbc, "self-call") + " directRow=" + directRolledBack);

            reset(jdbc);
            try {
                priv.callPrivate("private-tx");
            } catch (IllegalStateException expected) {
                // privateTransactor 抛异常
            }
            ok &= check("privateTransactionalIgnored", exists(jdbc, "private-tx"),
                    "row=" + exists(jdbc, "private-tx"));

            reset(jdbc);
            caller.callWithoutOuterTransaction("inner-own-tx");
            ok &= check("transactionalIsBoundaryWithoutOuter", !exists(jdbc, "inner-own-tx"),
                    "row=" + exists(jdbc, "inner-own-tx"));

            System.out.println("RESULT " + (ok ? "PASS" : "FAIL") + " E16");
            System.exit(ok ? 0 : 1);
        }
    }

    private static void quietLogging() {
        try {
            Class<?> levelClass = Class.forName("ch.qos.logback.classic.Level");
            Object warn = levelClass.getField("WARN").get(null);
            Class<?> loggerClass = Class.forName("ch.qos.logback.classic.Logger");
            Object root = org.slf4j.LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
            loggerClass.getMethod("setLevel", levelClass).invoke(root, warn);
        } catch (Throwable ignored) {
            // 日志库缺失或非 logback 时忽略
        }
    }

    private static void ensureDatabase() throws Exception {
        try (Connection connection = DriverManager.getConnection(ROOT_URL, USER, PASSWORD);
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE IF NOT EXISTS e16_tx");
        }
    }

    private static void createTable(JdbcTemplate jdbc) {
        jdbc.execute("CREATE TABLE IF NOT EXISTS e16_account (" +
                "id BIGINT PRIMARY KEY AUTO_INCREMENT, tag VARCHAR(64) NOT NULL, " +
                "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
    }

    private static void reset(JdbcTemplate jdbc) {
        jdbc.execute("DELETE FROM e16_account");
    }

    private static boolean exists(JdbcTemplate jdbc, String tag) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM e16_account WHERE tag = ?", Integer.class, tag);
        return count != null && count > 0;
    }

    private static boolean check(String name, boolean condition, String detail) {
        System.out.println("ASSERT " + name + " " + (condition ? "OK" : "FAIL") + " " + detail);
        return condition;
    }

    // ---------- Spring 配置（CGLIB 代理） ----------

    @Configuration
    @EnableTransactionManagement
    static class TxConfig {
        @Bean
        DataSource dataSource() {
            HikariConfig config = new HikariConfig();
            config.setJdbcUrl(URL);
            config.setUsername(USER);
            config.setPassword(PASSWORD);
            config.setMaximumPoolSize(4);
            config.setPoolName("e16-pool");
            return new HikariDataSource(config);
        }

        @Bean
        JdbcTemplate jdbcTemplate(DataSource dataSource) {
            return new JdbcTemplate(dataSource);
        }

        @Bean
        PlatformTransactionManager transactionManager(DataSource dataSource) {
            DataSourceTransactionManager manager = new DataSourceTransactionManager(dataSource);
            manager.setNestedTransactionAllowed(true);
            return manager;
        }

        @Bean
        InnerService innerService(JdbcTemplate jdbc) {
            return new InnerService(jdbc);
        }

        @Bean
        OuterService outerService(JdbcTemplate jdbc, InnerService inner) {
            return new OuterService(jdbc, inner);
        }

        @Bean
        SelfService selfService(JdbcTemplate jdbc) {
            return new SelfService(jdbc);
        }

        @Bean
        PrivateService privateService(JdbcTemplate jdbc) {
            return new PrivateService(jdbc);
        }

        @Bean
        CallerService callerService(InnerService inner) {
            return new CallerService(inner);
        }
    }

    // ---------- 服务 ----------

    static class InnerService {
        private final JdbcTemplate jdbc;

        InnerService(JdbcTemplate jdbc) {
            this.jdbc = jdbc;
        }

        void insert(String tag) {
            jdbc.update("INSERT INTO e16_account(tag) VALUES (?)", tag);
        }

        @Transactional(propagation = Propagation.REQUIRED)
        public void insertRequired(String tag) {
            insert(tag);
        }

        @Transactional(propagation = Propagation.REQUIRED)
        public void insertRequiredThenThrow(String tag) {
            insert(tag);
            throw new IllegalStateException("inner boom");
        }

        @Transactional(propagation = Propagation.REQUIRES_NEW)
        public void insertRequiresNew(String tag) {
            insert(tag);
        }

        @Transactional(propagation = Propagation.NESTED)
        public void insertNestedThenThrow(String tag) {
            insert(tag);
            throw new IllegalStateException("nested boom");
        }

        @Transactional
        public void insertCheckedThenThrow(String tag) throws Exception {
            insert(tag);
            throw new Exception("checked boom");
        }

        @Transactional(rollbackFor = Exception.class)
        public void insertCheckedThenThrowRollbackFor(String tag) throws Exception {
            insert(tag);
            throw new Exception("checked boom with rollbackFor");
        }
    }

    static class OuterService {
        private final JdbcTemplate jdbc;
        private final InnerService inner;

        OuterService(JdbcTemplate jdbc, InnerService inner) {
            this.jdbc = jdbc;
            this.inner = inner;
        }

        void insert(String tag) {
            jdbc.update("INSERT INTO e16_account(tag) VALUES (?)", tag);
        }

        @Transactional
        public void requiredJoinOuterRollback() {
            insert("outer-req");
            inner.insertRequired("inner-req");
            throw new IllegalStateException("outer boom");
        }

        @Transactional
        public void requiresNewSurvivesOuterRollback() {
            insert("outer-rn");
            inner.insertRequiresNew("inner-rn");
            throw new IllegalStateException("outer boom rn");
        }

        @Transactional
        public void catchInnerRequiredException() {
            insert("outer-catch");
            try {
                inner.insertRequiredThenThrow("inner-catch");
            } catch (IllegalStateException swallowed) {
                // 吞掉异常，但内层已把事务标记为 rollback-only
            }
            insert("outer-after-catch");
        }

        @Transactional
        public void nestedExceptionSwallowed() {
            insert("outer-nested");
            try {
                inner.insertNestedThenThrow("inner-nested");
            } catch (IllegalStateException swallowed) {
                // NESTED 回滚到保存点
            }
            insert("outer-after-nested");
        }

        @Transactional
        public void checkedExceptionCommits() throws Exception {
            insert("outer-checked");
            inner.insertCheckedThenThrow("inner-checked");
        }

        @Transactional
        public void checkedExceptionRollbackFor() throws Exception {
            insert("outer-checked-rf");
            inner.insertCheckedThenThrowRollbackFor("inner-checked-rf");
        }
    }

    static class SelfService {
        private final JdbcTemplate jdbc;

        SelfService(JdbcTemplate jdbc) {
            this.jdbc = jdbc;
        }

        @Transactional
        public void txInsertThenThrow(String tag) {
            jdbc.update("INSERT INTO e16_account(tag) VALUES (?)", tag);
            throw new IllegalStateException("self boom");
        }

        /** 同类 this 调用：绕过 Spring 代理，@Transactional 不生效。 */
        public void callOwnTransactionalMethod(String tag) {
            this.txInsertThenThrow(tag);
        }
    }

    static class PrivateService {
        private final JdbcTemplate jdbc;

        PrivateService(JdbcTemplate jdbc) {
            this.jdbc = jdbc;
        }

        @Transactional
        private void privateTx(String tag) {
            jdbc.update("INSERT INTO e16_account(tag) VALUES (?)", tag);
            throw new IllegalStateException("private boom");
        }

        public void callPrivate(String tag) {
            privateTx(tag);
        }
    }

    static class CallerService {
        private final InnerService inner;

        CallerService(InnerService inner) {
            this.inner = inner;
        }

        /** 无外层事务，通过代理调用 inner：inner 自己成为事务边界。 */
        public void callWithoutOuterTransaction(String tag) {
            try {
                inner.insertRequiredThenThrow(tag);
            } catch (IllegalStateException swallowed) {
                // 内层事务回滚
            }
        }
    }
}