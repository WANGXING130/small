package com.mall.seckill.core.repository;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 用真实 MySQL 验证 Spring 异常翻译：
 * - 唯一键冲突必须是 DuplicateKeyException；
 * - 非唯一约束冲突必须是非 DuplicateKey 的 DataAccessException（不同 MySQL/驱动
 *   可能翻译成 DataIntegrityViolationException 或 UncategorizedSQLException），
 *   不能误判成 DuplicateKey。
 *
 * 没有 Docker 时自动跳过，不阻塞普通单测。
 */
@Testcontainers(disabledWithoutDocker = true)
class MySqlExceptionTranslationTest {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0")
            .withDatabaseName("seckill_test")
            .withUsername("test")
            .withPassword("test");

    private static JdbcTemplate jdbc;

    @BeforeAll
    static void setUp() {
        MYSQL.start();
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        jdbc = new JdbcTemplate(dataSource);
    }

    @Test
    void duplicateKeyShouldTranslateToDuplicateKeyException() {
        jdbc.execute("DROP TABLE IF EXISTS duplicate_key_test");
        jdbc.execute("CREATE TABLE duplicate_key_test (id BIGINT PRIMARY KEY)");
        jdbc.update("INSERT INTO duplicate_key_test(id) VALUES (1)");

        assertThatThrownBy(() -> jdbc.update("INSERT INTO duplicate_key_test(id) VALUES (1)"))
                .isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void nonDuplicateIntegrityViolationShouldNotTranslateToDuplicateKey() {
        jdbc.execute("DROP TABLE IF EXISTS check_constraint_test");
        jdbc.execute("CREATE TABLE check_constraint_test (name VARCHAR(10), "
                + "CONSTRAINT chk_name CHECK (CHAR_LENGTH(name) <= 3))");

        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO check_constraint_test(name) VALUES ('too-long')"))
                .isInstanceOf(DataAccessException.class)
                .isNotInstanceOf(DuplicateKeyException.class);
    }
}
