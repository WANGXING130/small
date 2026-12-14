package com.mall.seckill.core.repository;

import com.mall.seckill.core.entity.SeckillActivity;
import com.mall.seckill.core.entity.SeckillActivityCreation;
import com.mall.seckill.core.entity.SeckillOrder;
import com.mall.seckill.core.entity.SeckillRefundTask;
import com.mall.seckill.core.entity.SeckillSku;
import com.mall.seckill.core.entity.SeckillStock;
import com.mall.seckill.core.repository.mapper.SeckillActivityMapper;
import com.mall.seckill.core.repository.mapper.SeckillOrderMapper;
import com.mall.seckill.core.repository.mapper.SeckillRefundTaskMapper;
import com.mall.seckill.core.repository.mapper.SeckillSkuMapper;
import com.mall.seckill.core.repository.mapper.SeckillStockMapper;
import com.mall.seckill.core.repository.mapper.StockFlowMapper;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证 seckill 全部 MyBatis mapper 的 SQL 与 record 构造映射（无 Docker 时跳过）。
 */
@Testcontainers(disabledWithoutDocker = true)
class SeckillRepositoryMyBatisIntegrationTest {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.36")
            .withDatabaseName("seckill_test")
            .withUsername("test")
            .withPassword("test");

    private static JdbcTemplate jdbc;
    private static SeckillActivityRepository activities;
    private static SeckillSkuRepository skus;
    private static SeckillStockRepository stocks;
    private static SeckillOrderRepository orders;
    private static SeckillRefundTaskRepository refundTasks;
    private static StockFlowRepository flows;

    @BeforeAll
    static void setUp() throws Exception {
        MYSQL.start();
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        jdbc = new JdbcTemplate(dataSource);
        createSchema();

        Configuration configuration = new Configuration(
                new Environment("test", new SpringManagedTransactionFactory(), dataSource));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.setArgNameBasedConstructorAutoMapping(true);
        configuration.addMapper(SeckillActivityMapper.class);
        configuration.addMapper(SeckillSkuMapper.class);
        configuration.addMapper(SeckillStockMapper.class);
        configuration.addMapper(SeckillOrderMapper.class);
        configuration.addMapper(SeckillRefundTaskMapper.class);
        configuration.addMapper(StockFlowMapper.class);
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);
        SqlSessionTemplate template = new SqlSessionTemplate(factory);

        activities = new SeckillActivityRepository(template.getMapper(SeckillActivityMapper.class));
        skus = new SeckillSkuRepository(template.getMapper(SeckillSkuMapper.class));
        stocks = new SeckillStockRepository(template.getMapper(SeckillStockMapper.class));
        orders = new SeckillOrderRepository(template.getMapper(SeckillOrderMapper.class));
        refundTasks = new SeckillRefundTaskRepository(
                template.getMapper(SeckillRefundTaskMapper.class));
        flows = new StockFlowRepository(template.getMapper(StockFlowMapper.class));
    }

    @Test
    void shouldMapActivityWithAbbreviatedPayTimeoutColumn() {
        LocalDateTime now = LocalDateTime.now();
        long activityId = activities.insertDraft("promo", "req-1", now.minusMinutes(1),
                now.plusHours(1), 30, true, 1000L);

        SeckillActivityCreation draft = activities.findCreationById(activityId).orElseThrow();
        assertThat(draft.status()).isZero();
        assertThat(draft.createStatus()).isZero();
        assertThat(draft.allocated()).isZero();
        assertThat(draft.createdBy()).isEqualTo(1000L);
        assertThat(activities.findById(activityId).orElseThrow().status()).isZero();

        assertThat(activities.activateCreation(activityId, 1000L)).isEqualTo(1);
        SeckillActivity activity = activities.findById(activityId).orElseThrow();
        assertThat(activity.name()).isEqualTo("promo");
        assertThat(activity.status()).isEqualTo(1);
        assertThat(activity.payTimeoutSeconds()).isEqualTo(30);
        assertThat(activity.releaseQuotaOnCancel()).isTrue();
        assertThat(activities.findIdByRequestId("req-1")).contains(activityId);

        assertThat(activities.updatePreheatStatus(activityId, 2)).isEqualTo(1);
        assertThat(activities.findCompensatableAfter(now, 0, 10))
                .extracting(SeckillActivity::id).contains(activityId);
    }

    @Test
    void shouldFindAndRecycleEndedActivity() {
        LocalDateTime now = LocalDateTime.now();
        long activityId = activities.insertDraft("recycle", "req-recycle", now.minusHours(2),
                now.minusHours(1), 30, false, null);
        assertThat(activities.activateCreation(activityId, null)).isEqualTo(1);
        jdbc.update("INSERT INTO stock_allocation(activity_id, sku_id, biz_no, direction, quantity, "
                + "status, recycled) VALUES (?, 2001, 'ALLOC-1', 1, 10, 1, 0)", activityId);

        assertThat(activities.findRecyclable(now, 10)).contains(activityId);
        assertThat(activities.markRecycled(activityId)).isEqualTo(1);
        assertThat(activities.findRecyclable(now, 10)).doesNotContain(activityId);
        assertThat(activities.findById(activityId).orElseThrow().status()).isEqualTo(3);

        long cancelledId = activities.insertDraft("cancel", "req-cancel", now, now.plusHours(1),
                30, false, null);
        assertThat(activities.activateCreation(cancelledId, null)).isEqualTo(1);
        assertThat(activities.markCancelled(cancelledId)).isEqualTo(1);
        assertThat(activities.findById(cancelledId).orElseThrow().status()).isEqualTo(4);
    }

    @Test
    void shouldMapSkuAndStockLifecycle() {
        long activityId = 1001L;
        assertThat(skus.insertDraft(activityId, 2001L, new BigDecimal("9.90"), 5))
                .isEqualTo(2001L);
        assertThat(skus.findByActivityId(activityId)).hasSize(1);
        SeckillSku sku = skus.findByActivityIdAndSkuId(activityId, 2001L).orElseThrow();
        assertThat(sku.seckillPrice()).isEqualByComparingTo("9.90");
        assertThat(sku.totalStock()).isEqualTo(5);
        assertThat(sku.status()).isZero();
        assertThat(skus.enableByActivity(activityId)).isEqualTo(1);
        assertThat(skus.findByActivityIdAndSkuId(activityId, 2001L).orElseThrow().status())
                .isEqualTo(1);

        stocks.insert(activityId, 2001L, 5);
        assertThat(stocks.deduct(activityId, 2001L, 2)).isEqualTo(1);
        SeckillStock afterDeduct = stocks.find(activityId, 2001L).orElseThrow();
        assertThat(afterDeduct.stock()).isEqualTo(3);
        assertThat(afterDeduct.sold()).isEqualTo(2);
        assertThat(stocks.deduct(activityId, 2001L, 10)).isZero();

        assertThat(stocks.restore(activityId, 2001L, 2)).isEqualTo(1);
        SeckillStock afterRestore = stocks.findForUpdate(activityId, 2001L).orElseThrow();
        assertThat(afterRestore.stock()).isEqualTo(5);
        assertThat(afterRestore.sold()).isZero();
        assertThat(stocks.findAllForUpdate(activityId)).hasSize(1);

        assertThat(stocks.clearStock(activityId, 2001L)).isEqualTo(1);
        assertThat(stocks.find(activityId, 2001L).orElseThrow().stock()).isZero();
    }


    @Test
    void shouldMapActivityCreateManualLifecycle() {
        LocalDateTime now = LocalDateTime.now();
        long manualId = activities.insertDraft("manual", "req-manual", now.minusMinutes(1),
                now.plusHours(1), 30, true, 7L);
        assertThat(activities.markCreationManual(manualId, "RESERVE", "库存不足", 1000L))
                .isEqualTo(1);
        SeckillActivityCreation manual = activities.findCreationById(manualId).orElseThrow();
        assertThat(manual.createStatus()).isEqualTo(2);
        assertThat(manual.failedStep()).isEqualTo("RESERVE");
        assertThat(manual.lastError()).isEqualTo("库存不足");
        assertThat(manual.lastOperator()).isEqualTo(1000L);
        assertThat(activities.findCreationsByCreateStatus(2, 10))
                .extracting(SeckillActivityCreation::id).contains(manualId);

        // 人工重试激活
        assertThat(activities.activateCreation(manualId, 1000L)).isEqualTo(1);
        SeckillActivityCreation active = activities.findCreationById(manualId).orElseThrow();
        assertThat(active.createStatus()).isEqualTo(1);
        assertThat(active.lastError()).isNull();
        assertThat(active.allocated()).isEqualTo(1);

        long abortedId = activities.insertDraft("aborted", "req-aborted", now.minusMinutes(1),
                now.plusHours(1), 30, true, 7L);
        assertThat(activities.markCreationAborting(abortedId, 1000L)).isEqualTo(1);
        SeckillActivityCreation aborting = activities.findCreationById(abortedId).orElseThrow();
        assertThat(aborting.status()).isEqualTo(4);
        assertThat(aborting.createStatus()).isEqualTo(4);
        assertThat(activities.markAbortFailed(abortedId, "释放失败", 1000L)).isEqualTo(1);
        assertThat(activities.findCreationById(abortedId).orElseThrow().lastError())
                .isEqualTo("释放失败");
        assertThat(activities.markCreationAborted(abortedId, "人工中止", 1000L)).isEqualTo(1);
        SeckillActivityCreation aborted = activities.findCreationById(abortedId).orElseThrow();
        assertThat(aborted.status()).isEqualTo(4);
        assertThat(aborted.createStatus()).isEqualTo(3);

        long stuckId = activities.insertDraft("stuck", "req-stuck", now.minusMinutes(1),
                now.plusHours(1), 30, true, 7L);
        jdbc.update("UPDATE seckill_activity SET created_at = ? WHERE id = ?",
                now.minusMinutes(30), stuckId);
        assertThat(activities.markStuckCreations(now.minusMinutes(10), 10)).isGreaterThanOrEqualTo(1);
        SeckillActivityCreation stuck = activities.findCreationById(stuckId).orElseThrow();
        assertThat(stuck.createStatus()).isEqualTo(2);
        assertThat(stuck.failedStep()).isEqualTo("STUCK");
    }

    @Test
    void shouldMapOrderLifecycleAndExpiredQuery() {
        LocalDateTime now = LocalDateTime.now();
        long activityId = 3001L;
        orders.insert("S-1", "att-1", activityId, 2001L, 9L, 1,
                new BigDecimal("9.90"), new BigDecimal("9.90"), now.minusSeconds(1));

        SeckillOrder order = orders.findByOrderNo("S-1").orElseThrow();
        assertThat(order.attemptId()).isEqualTo("att-1");
        assertThat(order.quantity()).isEqualTo(1);
        assertThat(order.expireTime()).isNotNull();
        assertThat(orders.findByAttemptId("att-1")).isPresent();
        assertThat(orders.findByActivitySkuUser(activityId, 2001L, 9L)).isPresent();
        assertThat(orders.findLatestByActivitySkuUser(activityId, 2001L, 9L)).isPresent();
        assertThat(orders.findExpired(now, 10)).extracting(it -> it.orderNo())
                .contains("S-1");
        assertThat(orders.existsUnpaidByActivity(activityId)).isTrue();
        assertThat(orders.countByActivity(activityId)).isEqualTo(1);
        assertThat(orders.cancel("S-1", "timeout")).isEqualTo(1);
        assertThat(orders.findByOrderNo("S-1").orElseThrow().status()).isEqualTo(2);
        assertThat(orders.existsUnpaidByActivity(activityId)).isFalse();

        orders.insert("S-2", "att-2", activityId, 2001L, 10L, 1,
                new BigDecimal("9.90"), new BigDecimal("9.90"), now.plusMinutes(5));
        assertThat(orders.markPaid("S-2")).isEqualTo(1);
        assertThat(orders.findByOrderNo("S-2").orElseThrow().status()).isEqualTo(1);
        assertThat(orders.markRefunded("S-2")).isEqualTo(1);
        assertThat(orders.findByOrderNo("S-2").orElseThrow().status()).isEqualTo(3);
    }

    @Test
    void shouldMapRefundTaskAndStockFlow() {
        LocalDateTime now = LocalDateTime.now();
        refundTasks.insert("R-1", "S-1", "att-1", 3001L, 2001L, 9L);
        SeckillRefundTask task = refundTasks.findByRefundNo("R-1").orElseThrow();
        assertThat(task.status()).isZero();
        assertThat(task.attemptCount()).isZero();

        // 测试容器默认 UTC，而应用连接使用 Asia/Shanghai；用足够早的时间避免时区偏移
        assertThat(refundTasks.incrementAttempt("R-1", now.minusDays(1),
                "REDIS_ERROR: " + "x".repeat(500))).isEqualTo(1);
        SeckillRefundTask retried = refundTasks.findByRefundNo("R-1").orElseThrow();
        assertThat(retried.attemptCount()).isEqualTo(1);
        assertThat(retried.lastError()).hasSize(240);
        assertThat(refundTasks.findProcessing(10)).extracting(SeckillRefundTask::refundNo)
                .contains("R-1");

        assertThat(refundTasks.markFailed("R-1", "REDIS_ERROR: down")).isEqualTo(1);
        assertThat(refundTasks.findDeadRetryable(10))
                .extracting(SeckillRefundTask::refundNo).contains("R-1");
        assertThat(refundTasks.markDeadReason("R-1", "DEAD_PERMANENT: closed")).isEqualTo(1);
        assertThat(refundTasks.findDeadRetryable(10)).isEmpty();
        assertThat(refundTasks.markSuccess("R-1")).isEqualTo(1);
        assertThat(refundTasks.findByRefundNo("R-1").orElseThrow().status()).isEqualTo(1);

        flows.insert(3001L, 2001L, "S-1", 1, 1, 10, 9, "deduct");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stock_flow", Integer.class))
                .isEqualTo(1);
    }

    private static void createSchema() {
        jdbc.execute("""
                CREATE TABLE seckill_activity (
                  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
                  name VARCHAR(128) NOT NULL,
                  request_id VARCHAR(64) NULL,
                  start_time DATETIME(3) NOT NULL,
                  end_time DATETIME(3) NOT NULL,
                  status TINYINT NOT NULL DEFAULT 0,
                  preheat_status TINYINT NOT NULL DEFAULT 0,
                  stock_recycled TINYINT NOT NULL DEFAULT 0,
                  recycled_at DATETIME(3) NULL,
                  pay_timeout_sec INT NOT NULL DEFAULT 900,
                  release_quota_on_cancel TINYINT NOT NULL DEFAULT 1,
                  allocated TINYINT NOT NULL DEFAULT 0,
                  create_status TINYINT NOT NULL DEFAULT 1,
                  last_error VARCHAR(512) NULL,
                  failed_at DATETIME(3) NULL,
                  failed_step VARCHAR(32) NULL,
                  last_operator BIGINT NULL,
                  last_operation VARCHAR(32) NULL,
                  last_operation_at DATETIME(3) NULL,
                  created_by BIGINT NOT NULL DEFAULT 0,
                  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                  PRIMARY KEY (id),
                  UNIQUE KEY uk_request_id (request_id)
                ) ENGINE=InnoDB
                """);
        jdbc.execute("""
                CREATE TABLE seckill_sku (
                  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
                  activity_id BIGINT UNSIGNED NOT NULL,
                  sku_id BIGINT UNSIGNED NOT NULL,
                  seckill_price DECIMAL(10,2) NOT NULL,
                  total_stock INT NOT NULL,
                  limit_per_user TINYINT NOT NULL DEFAULT 1,
                  status TINYINT NOT NULL DEFAULT 1,
                  PRIMARY KEY (id),
                  UNIQUE KEY uk_aid_sku (activity_id, sku_id)
                ) ENGINE=InnoDB
                """);
        jdbc.execute("""
                CREATE TABLE seckill_stock (
                  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
                  activity_id BIGINT UNSIGNED NOT NULL,
                  sku_id BIGINT UNSIGNED NOT NULL,
                  stock INT NOT NULL,
                  sold INT NOT NULL DEFAULT 0,
                  version INT NOT NULL DEFAULT 0,
                  PRIMARY KEY (id),
                  UNIQUE KEY uk_aid_sku (activity_id, sku_id)
                ) ENGINE=InnoDB
                """);
        jdbc.execute("""
                CREATE TABLE seckill_order (
                  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
                  order_no VARCHAR(32) NOT NULL,
                  attempt_id VARCHAR(64) NOT NULL,
                  activity_id BIGINT UNSIGNED NOT NULL,
                  sku_id BIGINT UNSIGNED NOT NULL,
                  user_id BIGINT UNSIGNED NOT NULL,
                  quantity INT NOT NULL DEFAULT 1,
                  seckill_price DECIMAL(10,2) NOT NULL,
                  pay_amount DECIMAL(10,2) NOT NULL,
                  status TINYINT NOT NULL DEFAULT 0,
                  expire_time DATETIME(3) NOT NULL,
                  pay_time DATETIME(3) NULL,
                  cancel_time DATETIME(3) NULL,
                  cancel_reason VARCHAR(64) NULL,
                  PRIMARY KEY (id),
                  UNIQUE KEY uk_order_no (order_no),
                  UNIQUE KEY uk_attempt_id (attempt_id)
                ) ENGINE=InnoDB
                """);
        jdbc.execute("""
                CREATE TABLE seckill_refund_task (
                  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
                  refund_no VARCHAR(32) NOT NULL,
                  order_no VARCHAR(32) NOT NULL,
                  attempt_id VARCHAR(64) NOT NULL,
                  activity_id BIGINT UNSIGNED NOT NULL,
                  sku_id BIGINT UNSIGNED NOT NULL,
                  user_id BIGINT UNSIGNED NOT NULL,
                  status TINYINT NOT NULL DEFAULT 0,
                  attempt_count INT NOT NULL DEFAULT 0,
                  next_retry_at DATETIME(3) NULL,
                  last_error VARCHAR(255) NULL,
                  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                  PRIMARY KEY (id),
                  UNIQUE KEY uk_refund_no (refund_no)
                ) ENGINE=InnoDB
                """);
        jdbc.execute("""
                CREATE TABLE stock_flow (
                  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
                  activity_id BIGINT UNSIGNED NOT NULL,
                  sku_id BIGINT UNSIGNED NOT NULL,
                  biz_no VARCHAR(64) NOT NULL,
                  biz_type TINYINT NOT NULL,
                  quantity INT NOT NULL,
                  before_stock INT NOT NULL,
                  after_stock INT NOT NULL,
                  remark VARCHAR(255) NULL,
                  PRIMARY KEY (id),
                  UNIQUE KEY uk_biz_type (biz_no, biz_type)
                ) ENGINE=InnoDB
                """);
        jdbc.execute("""
                CREATE TABLE stock_allocation (
                  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
                  activity_id BIGINT UNSIGNED NOT NULL,
                  sku_id BIGINT UNSIGNED NOT NULL,
                  biz_no VARCHAR(64) NOT NULL,
                  direction TINYINT NOT NULL,
                  quantity INT NOT NULL,
                  status TINYINT NOT NULL DEFAULT 0,
                  recycled TINYINT NOT NULL DEFAULT 0,
                  PRIMARY KEY (id),
                  UNIQUE KEY uk_biz_no (biz_no)
                ) ENGINE=InnoDB
                """);
    }
}
