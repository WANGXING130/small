package com.mall.payment.repository;

import com.mall.payment.entity.PayOrder;
import com.mall.payment.entity.PayRefund;
import com.mall.payment.entity.PaymentOutboxEvent;
import com.mall.payment.repository.mapper.PayOrderMapper;
import com.mall.payment.repository.mapper.PayRefundMapper;
import com.mall.payment.repository.mapper.PaymentOutboxEventMapper;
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
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证 MyBatis mapper XML 的 SQL 与 record 构造映射（本地无 Docker 时自动跳过）。
 */
@Testcontainers(disabledWithoutDocker = true)
class PayRepositoryMyBatisIntegrationTest {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.36")
            .withDatabaseName("payment_test")
            .withUsername("test")
            .withPassword("test");

    private static SqlSessionFactory factory;

    @BeforeAll
    static void setUp() throws Exception {
        try (Connection connection = DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
             Statement statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE pay_order (
                      id BIGINT AUTO_INCREMENT PRIMARY KEY,
                      pay_no VARCHAR(64) NOT NULL,
                      biz_type INT NOT NULL,
                      order_no VARCHAR(64) NOT NULL,
                      user_id BIGINT NOT NULL,
                      amount DECIMAL(12,2) NOT NULL,
                      status INT NOT NULL DEFAULT 0,
                      paid_at DATETIME(3) NULL,
                      created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                      UNIQUE KEY uk_pay_no (pay_no),
                      UNIQUE KEY uk_biz_order (biz_type, order_no)
                    ) ENGINE=InnoDB
                    """);
            statement.execute("""
                    CREATE TABLE pay_refund (
                      id BIGINT AUTO_INCREMENT PRIMARY KEY,
                      refund_no VARCHAR(64) NOT NULL,
                      pay_no VARCHAR(64) NOT NULL,
                      biz_type INT NOT NULL,
                      order_no VARCHAR(64) NOT NULL,
                      user_id BIGINT NOT NULL,
                      amount DECIMAL(12,2) NOT NULL,
                      reason VARCHAR(255),
                      status INT NOT NULL DEFAULT 1,
                      created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                      UNIQUE KEY uk_refund_no (refund_no),
                      UNIQUE KEY uk_pay_no (pay_no)
                    ) ENGINE=InnoDB
                    """);
            statement.execute("""
                    CREATE TABLE payment_outbox_event (
                      id BIGINT AUTO_INCREMENT PRIMARY KEY,
                      event_id VARCHAR(64) NOT NULL,
                      event_type VARCHAR(64) NOT NULL,
                      payload TEXT NOT NULL,
                      status TINYINT NOT NULL DEFAULT 0,
                      retry_count INT NOT NULL DEFAULT 0,
                      next_retry_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                      last_error VARCHAR(255),
                      created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                      sent_at DATETIME(3),
                      claimed_by VARCHAR(64),
                      claimed_at DATETIME(3),
                      UNIQUE KEY uk_event_id (event_id)
                    ) ENGINE=InnoDB
                    """);
        }

        DataSource dataSource = new UnpooledDataSource("com.mysql.cj.jdbc.Driver",
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        Configuration configuration = new Configuration(
                new Environment("test", new JdbcTransactionFactory(), dataSource));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.setArgNameBasedConstructorAutoMapping(true);
        configuration.addMapper(PayOrderMapper.class);
        configuration.addMapper(PayRefundMapper.class);
        configuration.addMapper(PaymentOutboxEventMapper.class);
        factory = new SqlSessionFactoryBuilder().build(configuration);
    }

    @BeforeEach
    void cleanTables() throws Exception {
        try (Connection connection = DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("DELETE FROM pay_order");
            statement.executeUpdate("DELETE FROM pay_refund");
            statement.executeUpdate("DELETE FROM payment_outbox_event");
        }
    }

    @Test
    void shouldMapPayOrderRecordAndConditionalUpdates() {
        try (SqlSession session = factory.openSession(true)) {
            PayOrderMapper mapper = session.getMapper(PayOrderMapper.class);

            mapper.insert("P-1", 1, "N-1", 1L, new BigDecimal("10.00"));
            PayOrder pay = mapper.findByPayNo("P-1");

            assertThat(pay.payNo()).isEqualTo("P-1");
            assertThat(pay.orderNo()).isEqualTo("N-1");
            assertThat(pay.amount()).isEqualByComparingTo("10.00");
            assertThat(pay.status()).isZero();
            assertThat(pay.createdAt()).isNotNull();
            assertThat(pay.paidAt()).isNull();
            assertThat(mapper.findByBizOrder(1, "N-1").id()).isEqualTo(pay.id());

            assertThat(mapper.markPaid("P-1")).isEqualTo(1);
            PayOrder paid = mapper.findByPayNo("P-1");
            assertThat(paid.isPaid()).isTrue();
            assertThat(paid.paidAt()).isNotNull();

            assertThat(mapper.markRefunded("P-1")).isEqualTo(1);
            assertThat(mapper.findByPayNo("P-1").status()).isEqualTo(4);
        }
    }

    @Test
    void shouldMapPayRefundRecord() {
        try (SqlSession session = factory.openSession(true)) {
            PayOrderMapper orderMapper = session.getMapper(PayOrderMapper.class);
            PayRefundMapper refundMapper = session.getMapper(PayRefundMapper.class);

            orderMapper.insert("P-2", 1, "N-2", 1L, new BigDecimal("20.00"));
            refundMapper.insert("R-2", "P-2", 1, "N-2", 1L, new BigDecimal("20.00"), "test");

            PayRefund refund = refundMapper.findByPayNo("P-2");
            assertThat(refund.refundNo()).isEqualTo("R-2");
            assertThat(refund.payNo()).isEqualTo("P-2");
            assertThat(refund.amount()).isEqualByComparingTo("20.00");
            assertThat(refund.status()).isEqualTo(1);
            assertThat(refund.createdAt()).isNotNull();
        }
    }

    @Test
    void shouldMapPaymentOutboxRetryAndSent() {
        try (SqlSession session = factory.openSession(true)) {
            PaymentOutboxEventMapper mapper = session.getMapper(PaymentOutboxEventMapper.class);
            mapper.insert("e-1", "REFUND_COMPENSATION",
                    "{\"refundNo\":\"R-1\",\"payNo\":\"P-1\",\"bizType\":2,\"orderNo\":\"S-1\"}");

            PaymentOutboxEvent event = mapper.findByEventId("e-1");
            assertThat(event.status()).isZero();
            assertThat(event.retryCount()).isZero();
            assertThat(event.eventType()).isEqualTo("REFUND_COMPENSATION");
            assertThat(event.payload()).contains("R-1");
            LocalDateTime now = LocalDateTime.now();
            LocalDateTime staleBefore = now.minusSeconds(60);
            LocalDateTime dueNow = now.plusSeconds(1);
            assertThat(mapper.findPending(dueNow, staleBefore, 10))
                    .extracting(PaymentOutboxEvent::eventId)
                    .contains("e-1");
            assertThat(mapper.claim(event.id(), "worker-1", dueNow, staleBefore)).isEqualTo(1);
            assertThat(mapper.claim(event.id(), "worker-2", dueNow, staleBefore)).isZero();
            assertThat(mapper.findPending(dueNow, staleBefore, 10)).isEmpty();

            LocalDateTime staleNow = now.plusSeconds(120);
            assertThat(mapper.claim(event.id(), "worker-2", staleNow,
                    staleNow.minusSeconds(60))).isEqualTo(1);
            assertThat(mapper.markRetry(event.id(), now.plusSeconds(30),
                    "retry-error", 2)).isEqualTo(1);
            PaymentOutboxEvent retried = mapper.findByEventId("e-1");
            assertThat(retried.retryCount()).isEqualTo(1);
            assertThat(retried.lastError()).isEqualTo("retry-error");
            assertThat(retried.claimedBy()).isNull();
            assertThat(retried.claimedAt()).isNull();
            assertThat(mapper.countByStatus(0)).isEqualTo(1);

            assertThat(mapper.markSent(event.id())).isEqualTo(1);
            PaymentOutboxEvent sent = mapper.findByEventId("e-1");
            assertThat(sent.status()).isEqualTo(1);
            assertThat(sent.sentAt()).isNotNull();
            assertThat(mapper.countByStatus(1)).isEqualTo(1);
            assertThat(mapper.markSent(event.id())).isZero();
        }
    }

    @Test
    void shouldPagePendingAndPaidOrdersAndMarkClosed() {
        try (SqlSession session = factory.openSession(true)) {
            PayOrderMapper mapper = session.getMapper(PayOrderMapper.class);
            mapper.insert("P-PENDING-1", 1, "N-P1", 1L, new BigDecimal("1.00"));
            mapper.insert("P-PENDING-2", 1, "N-P2", 1L, new BigDecimal("2.00"));
            mapper.insert("P-PAID", 1, "N-PAID", 1L, new BigDecimal("3.00"));
            mapper.markPaid("P-PAID");

            assertThat(mapper.findPendingAfter(0, 10))
                    .extracting(PayOrder::payNo)
                    .containsExactly("P-PENDING-1", "P-PENDING-2");
            assertThat(mapper.findPaidAfter(0, 10))
                    .extracting(PayOrder::payNo)
                    .containsExactly("P-PAID");

            long paidId = mapper.findByPayNo("P-PAID").id();
            mapper.insert("P-PENDING-3", 1, "N-P3", 1L, new BigDecimal("4.00"));
            assertThat(mapper.findPendingAfter(paidId, 10))
                    .extracting(PayOrder::payNo)
                    .containsExactly("P-PENDING-3");

            assertThat(mapper.markClosed("P-PENDING-1")).isEqualTo(1);
            assertThat(mapper.findByPayNo("P-PENDING-1").status()).isEqualTo(2);
            assertThat(mapper.findPendingAfter(0, 10))
                    .extracting(PayOrder::payNo)
                    .containsExactly("P-PENDING-2", "P-PENDING-3");
        }
    }
}
