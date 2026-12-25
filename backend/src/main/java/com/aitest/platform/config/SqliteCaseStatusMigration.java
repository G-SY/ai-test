package com.aitest.platform.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 兼容历史 SQLite 库：test_case_task.status 上的 CHECK 约束是首次建表时按当时的 CaseStatus 枚举写死的，
 * Hibernate 的 ddl-auto=update 只会补列、不会改已有约束；新增状态值（如 CASES_STAGED）写库会直接报
 * SQLITE_CONSTRAINT_CHECK。这里在启动时检查建表语句，缺新状态就按新枚举重建一次表并搬回原数据（幂等）。
 * MySQL/PostgreSQL 等其它库不做处理。
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 100)
@RequiredArgsConstructor
public class SqliteCaseStatusMigration implements ApplicationRunner {

    private static final String TABLE = "test_case_task";
    private static final String LEGACY_TABLE = "test_case_task__legacy";
    private static final String STATUS_CHECK =
            "check (status in ('CREATED','POINTS_READY','CASES_STAGED','CASES_READY','FAILED'))";
    private static final Pattern STATUS_CHECK_PATTERN =
            Pattern.compile("check\\s*\\(\\s*status\\s+in\\s*\\([^)]*\\)\\s*\\)", Pattern.CASE_INSENSITIVE);
    private static final Pattern CREATE_TABLE_PATTERN =
            Pattern.compile("CREATE\\s+TABLE\\s+" + TABLE, Pattern.CASE_INSENSITIVE);

    private final DataSource dataSource;

    @Override
    public void run(ApplicationArguments args) {
        try (Connection connection = dataSource.getConnection()) {
            if (!isSqlite(connection)) {
                return;
            }
            String ddl = tableSql(connection);
            if (ddl == null) {
                return;
            }
            Matcher check = STATUS_CHECK_PATTERN.matcher(ddl);
            if (!check.find() || ddl.contains("'CASES_STAGED'")) {
                return;
            }
            Matcher create = CREATE_TABLE_PATTERN.matcher(ddl);
            if (!create.find()) {
                log.warn("未识别的 {} 建表语句，跳过 status 约束迁移", TABLE);
                return;
            }
            String newDdl = ddl.substring(0, create.start()) + "CREATE TABLE " + TABLE
                    + ddl.substring(create.end());
            newDdl = STATUS_CHECK_PATTERN.matcher(newDdl).replaceFirst(Matcher.quoteReplacement(STATUS_CHECK));
            List<String> columns = columns(connection);
            if (columns.isEmpty()) {
                return;
            }
            int rows = count(connection);
            migrate(connection, newDdl, columns, rows);
        } catch (SQLException e) {
            throw new IllegalStateException("SQLite 迁移 test_case_task.status 约束失败：" + e.getMessage(), e);
        }
    }

    private void migrate(Connection connection, String newDdl, List<String> columns, int rows) throws SQLException {
        boolean oldAutoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try (Statement st = connection.createStatement()) {
            st.execute("ALTER TABLE " + TABLE + " RENAME TO " + LEGACY_TABLE);
            st.execute(newDdl);
            String columnList = String.join(", ",
                    columns.stream().map(column -> "\"" + column.replace("\"", "\"\"") + "\"").toList());
            st.execute("INSERT INTO " + TABLE + " (" + columnList + ") SELECT " + columnList
                    + " FROM " + LEGACY_TABLE);
            st.execute("DROP TABLE " + LEGACY_TABLE);
            connection.commit();
            log.info("SQLite 迁移完成：{} 的 status CHECK 约束已包含 CASES_STAGED，搬回 {} 行原数据",
                    TABLE, rows);
        } catch (SQLException e) {
            connection.rollback();
            throw e;
        } finally {
            connection.setAutoCommit(oldAutoCommit);
        }
    }

    private boolean isSqlite(Connection connection) throws SQLException {
        String product = connection.getMetaData().getDatabaseProductName();
        return product != null && product.toLowerCase().contains("sqlite");
    }

    private String tableSql(Connection connection) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT sql FROM sqlite_master WHERE type = 'table' AND name = ?")) {
            ps.setString(1, TABLE);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    private List<String> columns(Connection connection) throws SQLException {
        List<String> columns = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT name FROM pragma_table_info(?)")) {
            ps.setString(1, TABLE);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    columns.add(rs.getString(1));
                }
            }
        }
        return columns;
    }

    private int count(Connection connection) throws SQLException {
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + TABLE)) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }
}
