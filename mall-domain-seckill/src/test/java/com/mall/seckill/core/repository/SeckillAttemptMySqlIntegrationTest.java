package com.mall.seckill.core.repository;

import com.mall.seckill.core.entity.SeckillAttempt;
import com.mall.seckill.core.repository.mapper.SeckillAttemptMapper;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 真实 MySQL 验证 V6 attempt 表和 claimOrdered 冲突回滚。
 * 没有可用 Docker 时自动跳过。
 */
@Testcontainers(disabledWithoutDocker = true)
class SeckillAttemptMySqlIntegrationTest {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0")
            .withCommand("--innodb-lock-wait-timeout=1")
            .withDatabaseName("seckill_test")
            .withUsername("test")
            .withPassword("test");

    private static JdbcTemplate jdbc;
    private static SeckillAttemptRepository attemptRepository;
    private static TransactionTemplate transactionTemplate;

    @BeforeAll
    static void setUp() {
        MYSQL.start();
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        jdbc = new JdbcTemplate(dataSource);
        Configuration configuration = new Configuration(
                new Environment("test", new SpringManagedTransactionFactory(), dataSource));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.setArgNameBasedConstructorAutoMapping(true);
        configuration.addMapper(SeckillAttemptMapper.class);
        SqlSessionFactory sqlSessionFactory = new SqlSessionFactoryBuilder().build(configuration);
        attemptRepository = new SeckillAttemptRepository(
                new SqlSessionTemplate(sqlSessionFactory).getMapper(SeckillAttemptMapper.class));
        transactionTemplate = new TransactionTemplate(new DataSourceTransactionManager(dataSource));

        jdbc.execute("CREATE TABLE seckill_attempt ("
                + "attempt_id VARCHAR(64) NOT NULL,"
                + "activity_id BIGINT UNSIGNED NOT NULL,"
                + "sku_id BIGINT UNSIGNED NOT NULL,"
                + "user_id BIGINT UNSIGNED NOT NULL,"
                + "status TINYINT NOT NULL,"
                + "order_no VARCHAR(32) NULL,"
                + "created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),"
                + "updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),"
                + "PRIMARY KEY (attempt_id),"
                + "KEY idx_created (created_at, attempt_id),"
                + "KEY idx_attempt_activity_created (activity_id, created_at)"
                + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        jdbc.execute("CREATE TABLE seckill_activity ("
                + "id BIGINT UNSIGNED NOT NULL PRIMARY KEY,"
                + "end_time DATETIME(3) NOT NULL"
                + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        jdbc.execute("CREATE TABLE test_order (order_no VARCHAR(32) PRIMARY KEY)");
    }

    @Test
    void shouldPersistAndFindOrderedAttempt() {
        jdbc.update("DELETE FROM seckill_attempt");
        attemptRepository.insertOrdered("att-1", 1001L, 2001L, 9L, "S-1");

        SeckillAttempt attempt = attemptRepository.findByAttemptId("att-1").orElseThrow();

        assertThat(attempt.status()).isEqualTo(SeckillAttempt.STATUS_ORDERED);
        assertThat(attempt.orderNo()).isEqualTo("S-1");
    }

    @Test
    void shouldDeleteAttemptsOlderThanRetention() {
        jdbc.update("DELETE FROM seckill_attempt");
        jdbc.update("INSERT INTO seckill_attempt(attempt_id, activity_id, sku_id, user_id, status, "
                        + "created_at) VALUES ('old-att', 1001, 2001, 9, 1, ?)",
                java.sql.Timestamp.valueOf(java.time.LocalDateTime.now().minusDays(31)));
        jdbc.update("INSERT INTO seckill_attempt(attempt_id, activity_id, sku_id, user_id, status) "
                + "VALUES ('new-att', 1001, 2001, 9, 1)");

        int deleted = attemptRepository.deleteOlderThan(
                java.time.LocalDateTime.now().minusDays(30), 100);

        assertThat(deleted).isEqualTo(1);
        assertThat(attemptRepository.findByAttemptId("old-att")).isEmpty();
        assertThat(attemptRepository.findByAttemptId("new-att")).isPresent();
    }

    @Test
    void shouldCleanOnlyAttemptsOfActivitiesPastStateRetention() {
        jdbc.update("DELETE FROM seckill_attempt");
        jdbc.update("DELETE FROM seckill_activity");
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO seckill_activity(id, end_time) VALUES (1001, ?)",
                Timestamp.valueOf(now.minusDays(4)));
        jdbc.update("INSERT INTO seckill_activity(id, end_time) VALUES (1002, ?)",
                Timestamp.valueOf(now.minusHours(1)));
        jdbc.update("INSERT INTO seckill_attempt(attempt_id, activity_id, sku_id, user_id, "
                        + "status, order_no, created_at) VALUES ('ended-att', 1001, 2001, 9, 1, 'S-1', ?)",
                Timestamp.valueOf(now.minusDays(5)));
        // 活动已结束，但 created_at 在 cutoff 之后：模拟手工插入/时钟异常的晚到 attempt，不应删除
        jdbc.update("INSERT INTO seckill_attempt(attempt_id, activity_id, sku_id, user_id, "
                        + "status, created_at) VALUES ('late-att', 1001, 2001, 9, 1, ?)",
                Timestamp.valueOf(now.minusMinutes(1)));
        attemptRepository.insertOrdered("active-att", 1002L, 2001L, 9L, "S-2");

        List<SeckillAttempt> attempts = attemptRepository.findAttemptsByActivityEndBefore(
                now.minusHours(72), 100);

        assertThat(attempts).extracting(SeckillAttempt::attemptId).containsExactly("ended-att");
        assertThat(attemptRepository.deleteByAttemptIds(
                attempts.stream().map(SeckillAttempt::attemptId).toList())).isEqualTo(1);
        assertThat(attemptRepository.findByAttemptId("ended-att")).isEmpty();
        assertThat(attemptRepository.findByAttemptId("late-att")).isPresent();
        assertThat(attemptRepository.findByAttemptId("active-att")).isPresent();
    }

    @Test
    void shouldDetectMissingColumnInSchemaProbe() {
        try {
            jdbc.execute("ALTER TABLE seckill_attempt DROP COLUMN order_no");
            assertThat(attemptRepository.schemaReady()).isFalse();
        } finally {
            jdbc.execute("ALTER TABLE seckill_attempt ADD COLUMN order_no VARCHAR(32) NULL "
                    + "AFTER status");
        }
        assertThat(attemptRepository.schemaReady()).isTrue();
    }

    @Test
    void shouldTranslateLockWaitTimeoutAtMapperLevel() throws Exception {
        jdbc.update("DELETE FROM seckill_attempt");
        jdbc.update("INSERT INTO seckill_attempt(attempt_id, activity_id, sku_id, user_id, status) "
                + "VALUES ('locked-att', 1001, 2001, 9, 1)");

        try (Connection locker = DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())) {
            locker.setAutoCommit(false);
            try (var statement = locker.createStatement()) {
                statement.execute("SELECT attempt_id FROM seckill_attempt "
                        + "WHERE attempt_id = 'locked-att' FOR UPDATE");
            }
            try {
                assertThatThrownBy(() -> attemptRepository.deleteByAttemptIds(List.of("locked-att")))
                        .isInstanceOf(org.springframework.dao.CannotAcquireLockException.class);
            } finally {
                locker.rollback();
            }
        }
    }

    @Test
    void shouldRollbackOrderWhenOrderedClaimConflictsWithFailedClaim() {
        jdbc.update("DELETE FROM seckill_attempt");
        jdbc.update("DELETE FROM test_order");
        attemptRepository.insertFailed("att-1", 1001L, 2001L, 9L);

        assertThatThrownBy(() -> transactionTemplate.execute(status -> {
            jdbc.update("INSERT INTO test_order(order_no) VALUES ('S-1')");
            attemptRepository.insertOrdered("att-1", 1001L, 2001L, 9L, "S-1");
            return null;
        })).isInstanceOf(DuplicateKeyException.class);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM test_order", Integer.class)).isZero();
        assertThat(attemptRepository.findByAttemptId("att-1").orElseThrow().status())
                .isEqualTo(SeckillAttempt.STATUS_FAILED);
    }
}
