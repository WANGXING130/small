package com.mall.seckill.service;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;



import static org.assertj.core.api.Assertions.assertThat;

/**
 * 在空库执行全部 Flyway 迁移，防止 V1–V13 的 SQL 漂移（无 Docker 时跳过）。
 */
@Testcontainers(disabledWithoutDocker = true)
class FlywayMigrationIntegrationTest {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.36")
            .withDatabaseName("seckill_test")
            .withUsername("test")
            .withPassword("test");

    @Test
    void shouldApplyAllMigrationsOnEmptyDatabase() throws Exception {
        Flyway flyway = Flyway.configure()
                .dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
                .locations("classpath:db/migration")
                .load();

        flyway.migrate();

        assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("13");
        try (Connection connection = DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())) {
            assertThat(tableExists(connection, "outbox_event")).isTrue();
            assertThat(tableExists(connection, "payment_outbox_event")).isTrue();
            assertThat(columnExists(connection, "seckill_activity", "allocated")).isTrue();
            assertThat(columnExists(connection, "stock_allocation", "recycled")).isTrue();
            assertThat(indexExists(connection, "stock_allocation",
                    "idx_allocation_activity_direction")).isTrue();
            assertThat(tableExists(connection, "seckill_allocation_reservation")).isTrue();
            assertThat(columnExists(connection, "seckill_activity", "create_status")).isTrue();
            assertThat(columnExists(connection, "seckill_activity", "last_error")).isTrue();
            assertThat(columnExists(connection, "seckill_activity", "failed_at")).isTrue();
            assertThat(columnExists(connection, "seckill_activity", "failed_step")).isTrue();
            assertThat(indexExists(connection, "seckill_activity",
                    "idx_create_status_created")).isTrue();
        }
    }

    private static boolean indexExists(Connection connection, String table, String index)
            throws Exception {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT COUNT(*) FROM information_schema.statistics "
                        + "WHERE table_schema = DATABASE() AND table_name = ? AND index_name = ?")) {
            statement.setString(1, table);
            statement.setString(2, index);
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                return result.getInt(1) > 0;
            }
        }
    }

    private static boolean tableExists(Connection connection, String table) throws Exception {
        return exists(connection, "SELECT COUNT(*) FROM information_schema.tables "
                + "WHERE table_schema = DATABASE() AND table_name = ?", table);
    }

    private static boolean columnExists(Connection connection, String table, String column)
            throws Exception {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT COUNT(*) FROM information_schema.columns "
                        + "WHERE table_schema = DATABASE() AND table_name = ? AND column_name = ?")) {
            statement.setString(1, table);
            statement.setString(2, column);
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                return result.getInt(1) > 0;
            }
        }
    }

    private static boolean exists(Connection connection, String sql, String value) throws Exception {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, value);
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                return result.getInt(1) > 0;
            }
        }
    }
}
