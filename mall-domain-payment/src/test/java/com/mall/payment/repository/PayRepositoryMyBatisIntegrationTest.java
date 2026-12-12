package com.mall.payment.repository;

import com.mall.payment.entity.PayOrder;
import com.mall.payment.entity.PayRefund;
import com.mall.payment.entity.PaymentAnomaly;
import com.mall.payment.repository.mapper.PayOrderMapper;
import com.mall.payment.repository.mapper.PayRefundMapper;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;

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
                    CREATE TABLE oms_order (
                      order_no VARCHAR(64) PRIMARY KEY,
                      status INT NOT NULL,
                      expire_time DATETIME(3) NOT NULL
                    ) ENGINE=InnoDB
                    """);
            statement.execute("""
                    CREATE TABLE seckill_order (
                      order_no VARCHAR(64) PRIMARY KEY,
                      status INT NOT NULL,
                      expire_time DATETIME(3) NOT NULL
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
        factory = new SqlSessionFactoryBuilder().build(configuration);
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
    void shouldCloseStalePendingOnly() throws Exception {
        try (SqlSession session = factory.openSession(true)) {
            PayOrderMapper mapper = session.getMapper(PayOrderMapper.class);
            mapper.insert("P-MISSING", 1, "N-MISSING", 1L, new BigDecimal("1.00"));
            mapper.insert("P-CLOSED", 1, "N-CLOSED", 1L, new BigDecimal("1.00"));
            mapper.insert("P-EXPIRED", 1, "N-EXPIRED", 1L, new BigDecimal("1.00"));
            mapper.insert("P-VALID", 1, "N-VALID", 1L, new BigDecimal("1.00"));
        }
        try (Connection connection = DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO oms_order(order_no, status, expire_time) "
                    + "VALUES ('N-CLOSED', 2, NOW(3) + INTERVAL 1 HOUR)");
            statement.executeUpdate("INSERT INTO oms_order(order_no, status, expire_time) "
                    + "VALUES ('N-EXPIRED', 0, NOW(3) - INTERVAL 1 HOUR)");
            statement.executeUpdate("INSERT INTO oms_order(order_no, status, expire_time) "
                    + "VALUES ('N-VALID', 0, NOW(3) + INTERVAL 1 HOUR)");
        }

        try (SqlSession session = factory.openSession(true)) {
            PayOrderMapper mapper = session.getMapper(PayOrderMapper.class);
            assertThat(mapper.closeStalePending(10)).isEqualTo(3);
            assertThat(mapper.findByPayNo("P-MISSING").status()).isEqualTo(2);
            assertThat(mapper.findByPayNo("P-CLOSED").status()).isEqualTo(2);
            assertThat(mapper.findByPayNo("P-EXPIRED").status()).isEqualTo(2);
            assertThat(mapper.findByPayNo("P-VALID").status()).isZero();
        }
    }

    @Test
    void shouldFindPaidAnomaliesWithNullableOrderStatus() throws Exception {
        try (SqlSession session = factory.openSession(true)) {
            PayOrderMapper mapper = session.getMapper(PayOrderMapper.class);
            mapper.insert("P-ANOMALY", 1, "N-ANOMALY", 1L, new BigDecimal("3.00"));
            mapper.insert("P-NOORDER", 1, "N-NOORDER", 1L, new BigDecimal("4.00"));
            mapper.markPaid("P-ANOMALY");
            mapper.markPaid("P-NOORDER");
        }
        try (Connection connection = DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO oms_order(order_no, status, expire_time) "
                    + "VALUES ('N-ANOMALY', 2, NOW(3) + INTERVAL 1 HOUR)");
        }

        try (SqlSession session = factory.openSession(true)) {
            List<PaymentAnomaly> anomalies = session.getMapper(PayOrderMapper.class)
                    .findPaidAnomalies(10);

            assertThat(anomalies).extracting(PaymentAnomaly::payNo)
                    .contains("P-ANOMALY", "P-NOORDER");
            assertThat(anomalies).filteredOn(it -> it.payNo().equals("P-ANOMALY"))
                    .singleElement().satisfies(it -> assertThat(it.orderStatus()).isEqualTo(2));
            assertThat(anomalies).filteredOn(it -> it.payNo().equals("P-NOORDER"))
                    .singleElement().satisfies(it -> assertThat(it.orderStatus()).isNull());
        }
    }
}
