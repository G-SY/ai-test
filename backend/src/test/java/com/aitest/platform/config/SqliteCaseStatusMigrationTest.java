package com.aitest.platform.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 历史 SQLite 库的 status CHECK 约束迁移：只缺新枚举时才重建表，数据不丢、可重复执行。
 */
class SqliteCaseStatusMigrationTest {

    @TempDir
    Path tempDir;

    @Test
    void rebuildsLegacyCheckConstraintAndKeepsRows() throws Exception {
        SQLiteDataSource dataSource = dataSource();
        try (Connection connection = dataSource.getConnection();
             Statement st = connection.createStatement()) {
            st.execute("CREATE TABLE test_case_task (id integer, case_count integer not null, "
                    + "cases_json TEXT, created_at timestamp not null, created_by varchar(64), "
                    + "message varchar(500), module_count integer not null, point_count integer not null, "
                    + "points_json TEXT, provider varchar(10) not null, requirement_file_name varchar(200), "
                    + "requirement_text TEXT, status varchar(20) not null check (status in "
                    + "('CREATED','POINTS_READY','CASES_READY','FAILED')), title varchar(200) not null, "
                    + "updated_at timestamp not null, topology_json TEXT, staged_case_count integer, "
                    + "staged_cases_json TEXT, primary key (id))");
            st.execute("INSERT INTO test_case_task (id, case_count, created_at, created_by, module_count, "
                    + "point_count, provider, status, title, updated_at) VALUES (1, 3, 0, 'admin', 1, 1, "
                    + "'MOCK', 'CASES_READY', '老任务', 0)");
        }

        new SqliteCaseStatusMigration(dataSource).run(null);

        try (Connection connection = dataSource.getConnection();
             Statement st = connection.createStatement()) {
            try (ResultSet rs = st.executeQuery(
                    "SELECT sql FROM sqlite_master WHERE type = 'table' AND name = 'test_case_task'")) {
                assertTrue(rs.next());
                assertTrue(rs.getString(1).contains("'CASES_STAGED'"));
            }
            st.execute("INSERT INTO test_case_task (id, case_count, created_at, created_by, module_count, "
                    + "point_count, provider, status, title, updated_at) VALUES (2, 0, 0, 'admin', 1, 1, "
                    + "'MOCK', 'CASES_STAGED', '新任务', 0)");
            try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM test_case_task")) {
                assertTrue(rs.next());
                assertEquals(2, rs.getInt(1));
            }
        }

        // 再跑一次应直接跳过，不重复重建也不丢数据
        new SqliteCaseStatusMigration(dataSource).run(null);
        try (Connection connection = dataSource.getConnection();
             Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM test_case_task")) {
            assertTrue(rs.next());
            assertEquals(2, rs.getInt(1));
        }
    }

    private SQLiteDataSource dataSource() {
        SQLiteDataSource dataSource = new SQLiteDataSource();
        dataSource.setUrl("jdbc:sqlite:" + tempDir.resolve("migration-test.db"));
        return dataSource;
    }
}
