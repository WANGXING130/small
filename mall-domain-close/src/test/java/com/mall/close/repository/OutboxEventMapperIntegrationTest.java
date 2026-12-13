package com.mall.close.repository;

import com.mall.close.entity.OutboxEvent;
import com.mall.close.repository.mapper.OutboxEventMapper;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证 outbox mapper 的真实 SQL（无 Docker 时跳过）。
 */
@Testcontainers(disabledWithoutDocker = true)
class OutboxEventMapperIntegrationTest {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.36")
            .withDatabaseName("close_test")
            .withUsername("test")
            .withPassword("test");

    private static SqlSessionFactory factory;

    @BeforeAll
    static void setUp() throws Exception {
        MYSQL.start();
        try (Connection connection = DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
             Statement statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE outbox_event (
                      id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
                      event_id VARCHAR(64) NOT NULL,
                      event_type VARCHAR(64) NOT NULL,
                      payload TEXT NOT NULL,
                      status TINYINT NOT NULL DEFAULT 0,
                      retry_count INT NOT NULL DEFAULT 0,
                      next_retry_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                      last_error VARCHAR(255) NULL,
                      created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                      sent_at DATETIME(3) NULL,
                      PRIMARY KEY (id),
                      UNIQUE KEY uk_event_id (event_id),
                      KEY idx_status_retry (status, next_retry_at)
                    ) ENGINE=InnoDB
                    """);
        }

        DataSource dataSource = new UnpooledDataSource("com.mysql.cj.jdbc.Driver",
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        Configuration configuration = new Configuration(
                new Environment("test", new JdbcTransactionFactory(), dataSource));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.setArgNameBasedConstructorAutoMapping(true);
        configuration.addMapper(OutboxEventMapper.class);
        factory = new SqlSessionFactoryBuilder().build(configuration);
    }

    @BeforeEach
    void clean() throws Exception {
        try (Connection connection = DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("DELETE FROM outbox_event");
        }
    }

    @Test
    void shouldInsertFindAndMarkSent() {
        try (SqlSession session = factory.openSession(true)) {
            OutboxEventMapper mapper = session.getMapper(OutboxEventMapper.class);
            mapper.insert("e-1", "ORDER_CREATED", "{}");
            List<OutboxEvent> pending = mapper.findPending(future(), 10);

            assertThat(pending).hasSize(1);
            assertThat(pending.get(0).eventId()).isEqualTo("e-1");
            assertThat(pending.get(0).status()).isZero();

            assertThat(mapper.markSent(pending.get(0).id())).isEqualTo(1);
            assertThat(mapper.findPending(future(), 10)).isEmpty();
        }
    }

    @Test
    void shouldRetryAndMoveToDeadAfterMaxAttempts() throws Exception {
        try (SqlSession session = factory.openSession(true)) {
            OutboxEventMapper mapper = session.getMapper(OutboxEventMapper.class);
            mapper.insert("e-2", "ORDER_CREATED", "{}");
            long id = mapper.findPending(future(), 10).get(0).id();

            assertThat(mapper.markRetry(id, LocalDateTime.now(), "boom", 2)).isEqualTo(1);
            OutboxEvent retried = mapper.findPending(future(), 10).get(0);
            assertThat(retried.retryCount()).isEqualTo(1);
            assertThat(retried.lastError()).isEqualTo("boom");

            assertThat(mapper.markRetry(id, LocalDateTime.now(), "boom", 2)).isEqualTo(1);
            assertThat(mapper.findPending(future(), 10)).isEmpty();
            assertThat(statusOf(id)).isEqualTo(2);
        }
    }

    private static int statusOf(long id) throws Exception {
        try (Connection connection = DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
             Statement statement = connection.createStatement();
             var result = statement.executeQuery("SELECT status FROM outbox_event WHERE id = " + id)) {
            result.next();
            return result.getInt(1);
        }
    }

    private static LocalDateTime future() {
        return LocalDateTime.now().plusDays(1);
    }
}
