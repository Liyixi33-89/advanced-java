package lab.mysql;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * E08 的 SQL 实验入口：读取同目录的 SQL 脚本，输出执行步骤与预期观测点。
 * 真实数据库操作通过 tools/run-e08-mysql.ps1 启动的临时 MySQL 实例完成。
 */
public final class MysqlSlowSqlLab {
    private MysqlSlowSqlLab() { }

    public static void main(String[] args) throws IOException {
        String sql = new String(MysqlSlowSqlLab.class.getResourceAsStream("/e08/schema.sql").readAllBytes(),
                StandardCharsets.UTF_8);
        System.out.println("E08 SQL loaded bytes=" + sql.length());
        boolean ok = sql.contains("CREATE TABLE") && sql.contains("CREATE INDEX") && sql.contains("UPDATE ... JOIN");
        System.out.println("ASSERT sqlLoaded " + (ok ? "OK" : "FAIL")
                + " bytes=" + sql.length());
        System.out.println("RESULT " + (ok ? "PASS" : "FAIL") + " E08");
        System.exit(ok ? 0 : 1);
    }
}