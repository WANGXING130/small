package com.mall.trade.repository;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.trade.api.dto.SeckillStockReserveCommand;
import com.mall.trade.api.dto.SeckillStockReserveItem;
import com.mall.trade.entity.InvStock;
import com.mall.trade.entity.NormalOrder;
import com.mall.trade.entity.NormalOrderItem;
import com.mall.trade.entity.ProductSku;
import com.mall.trade.service.InventoryAllocationService;
import com.mall.trade.service.ProductSkuService;
import com.mall.trade.repository.mapper.InvStockFlowMapper;
import com.mall.trade.repository.mapper.InvStockMapper;
import com.mall.trade.repository.mapper.NormalOrderMapper;
import com.mall.trade.repository.mapper.ProductSkuMapper;
import com.mall.trade.repository.mapper.SeckillAllocationReservationMapper;
import com.mall.trade.repository.mapper.StockAllocationMapper;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 验证 trade 全部 MyBatis mapper 的 SQL 与 record 构造映射（无 Docker 时跳过）。
 */
@Testcontainers(disabledWithoutDocker = true)
class TradeRepositoryMyBatisIntegrationTest {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.36")
            .withDatabaseName("trade_test")
            .withUsername("test")
            .withPassword("test");

    private static JdbcTemplate jdbc;
    private static ProductSkuRepository productSkus;
    private static InvStockRepository stocks;
    private static InvStockFlowRepository stockFlows;
    private static NormalOrderRepository orders;
    private static StockAllocationRepository allocations;
    private static SeckillAllocationReservationRepository reservations;
    private static InventoryAllocationService allocationService;
    private static TransactionTemplate transactions;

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
        configuration.addMapper(ProductSkuMapper.class);
        configuration.addMapper(InvStockMapper.class);
        configuration.addMapper(InvStockFlowMapper.class);
        configuration.addMapper(NormalOrderMapper.class);
        configuration.addMapper(StockAllocationMapper.class);
        configuration.addMapper(SeckillAllocationReservationMapper.class);
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);
        SqlSessionTemplate template = new SqlSessionTemplate(factory);

        productSkus = new ProductSkuRepository(template.getMapper(ProductSkuMapper.class));
        stocks = new InvStockRepository(template.getMapper(InvStockMapper.class));
        stockFlows = new InvStockFlowRepository(template.getMapper(InvStockFlowMapper.class));
        orders = new NormalOrderRepository(template.getMapper(NormalOrderMapper.class));
        allocations = new StockAllocationRepository(template.getMapper(StockAllocationMapper.class));
        reservations = new SeckillAllocationReservationRepository(
                template.getMapper(SeckillAllocationReservationMapper.class));
        ProductSkuService productSkuService = new ProductSkuService(productSkus);
        allocationService = new InventoryAllocationService(stocks, stockFlows, allocations,
                reservations, productSkuService);
        transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
    }

    @Test
    void shouldUpsertProductAndPreserveStatus() {
        productSkus.upsert(1L, "first", new BigDecimal("10.00"));
        ProductSku created = productSkus.findById(1L).orElseThrow();
        assertThat(created.name()).isEqualTo("first");
        assertThat(created.status()).isEqualTo(1);

        jdbc.update("UPDATE product_sku SET status = 0 WHERE sku_id = 1");
        productSkus.upsert(1L, "second", new BigDecimal("11.00"));
        ProductSku updated = productSkus.findById(1L).orElseThrow();
        assertThat(updated.name()).isEqualTo("second");
        assertThat(updated.price()).isEqualByComparingTo("11.00");
        assertThat(updated.status()).isZero();
    }

    @Test
    void shouldInsertAndUpdateInvStock() {
        stocks.ensureStock(1L, 10);
        assertThat(stocks.find(1L).orElseThrow().availableStock()).isEqualTo(10);
        stocks.ensureStock(1L, 999);
        assertThat(stocks.find(1L).orElseThrow().availableStock()).isEqualTo(10);

        stocks.setStock(1L, 20);
        assertThat(stocks.find(1L).orElseThrow().availableStock()).isEqualTo(20);

        assertThat(stocks.deduct(1L, 5)).isEqualTo(1);
        assertThat(stocks.find(1L).orElseThrow().availableStock()).isEqualTo(15);
        assertThat(stocks.deduct(1L, 100)).isZero();

        assertThat(stocks.restore(1L, 5)).isEqualTo(1);
        InvStock locked = stocks.findForUpdate(1L).orElseThrow();
        assertThat(locked.availableStock()).isEqualTo(20);
        assertThat(locked.lockedStock()).isZero();
    }

    @Test
    void shouldMapNormalOrderLifecycleAndItems() {
        LocalDateTime now = LocalDateTime.now();
        orders.insert("N-1", "req-1", 1L, 1, new BigDecimal("20.00"),
                new BigDecimal("20.00"), 0, now.minusSeconds(1));
        orders.insertItem("N-1", 1001L, 1, new BigDecimal("10.00"));
        orders.insertItem("N-1", 1002L, 1, new BigDecimal("10.00"));

        NormalOrder order = orders.findByClientRequestId(1L, "req-1").orElseThrow();
        assertThat(order.orderNo()).isEqualTo("N-1");
        assertThat(order.payAmount()).isEqualByComparingTo("20.00");
        assertThat(order.expireTime()).isNotNull();
        assertThat(orders.findByOrderNo("N-1")).isPresent();
        assertThat(orders.findItems("N-1")).extracting(NormalOrderItem::skuId)
                .containsExactly(1001L, 1002L);
        assertThat(orders.existsActiveBySku(1001L)).isTrue();
        assertThat(orders.findExpired(now, 10)).extracting(NormalOrder::orderNo)
                .contains("N-1");

        assertThat(orders.markPaidByPayment("N-1")).isEqualTo(1);
        assertThat(orders.findByOrderNo("N-1").orElseThrow().status()).isEqualTo(1);
        assertThat(orders.markRefundedByPayment("N-1")).isEqualTo(1);
        assertThat(orders.findByOrderNo("N-1").orElseThrow().status()).isEqualTo(3);

        orders.insert("N-2", "req-2", 1L, 1, new BigDecimal("1.00"),
                new BigDecimal("1.00"), 0, now.plusMinutes(5));
        assertThat(orders.cancel("N-2")).isEqualTo(1);
        assertThat(orders.findByOrderNo("N-2").orElseThrow().status()).isEqualTo(2);
    }

    @Test
    void shouldMapStockAllocationAndFlow() {
        allocations.insert(1L, 9L, "ALLOC-1", 1, 5);
        assertThat(allocations.existsUnrecycledBySku(9L)).isTrue();

        assertThat(allocations.markRecycledByActivity(1L)).isEqualTo(1);
        assertThat(allocations.existsUnrecycledBySku(9L)).isFalse();

        stockFlows.insert(9L, "N-1", 1, 1, 10, 9, "deduct");
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM inv_stock_flow WHERE biz_no = 'N-1'", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void shouldRollbackWholeReservationWhenAnySkuHasInsufficientStock() {
        long activityId = 9001L;
        long enoughSku = 7101L;
        long shortSku = 7102L;
        productSkus.upsert(enoughSku, "enough", new BigDecimal("1.00"));
        productSkus.upsert(shortSku, "short", new BigDecimal("1.00"));
        stocks.setStock(enoughSku, 10);
        stocks.setStock(shortSku, 1);

        assertThatThrownBy(() -> transactions.execute(status -> {
            allocationService.reserveForSeckill(new SeckillStockReserveCommand(activityId,
                    List.of(new SeckillStockReserveItem(enoughSku, 5),
                            new SeckillStockReserveItem(shortSku, 2))));
            return null;
        })).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.STOCK_NOT_ENOUGH));

        assertThat(stocks.find(enoughSku).orElseThrow().availableStock()).isEqualTo(10);
        assertThat(stocks.find(shortSku).orElseThrow().availableStock()).isEqualTo(1);
        assertThat(allocations.findByActivityIdAndDirection(activityId, 1)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM inv_stock_flow "
                + "WHERE biz_no LIKE 'ALLOC:9001:%'", Integer.class)).isZero();
    }

    @Test
    void shouldReserveOnceWhenRetriedWithSameActivity() {
        long activityId = 9002L;
        long skuId = 7103L;
        productSkus.upsert(skuId, "retry", new BigDecimal("1.00"));
        stocks.setStock(skuId, 10);
        SeckillStockReserveCommand command = new SeckillStockReserveCommand(activityId,
                List.of(new SeckillStockReserveItem(skuId, 5)));

        transactions.execute(status -> {
            allocationService.reserveForSeckill(command);
            return null;
        });
        transactions.execute(status -> {
            allocationService.reserveForSeckill(command);
            return null;
        });

        assertThat(stocks.find(skuId).orElseThrow().availableStock()).isEqualTo(5);
        assertThat(allocations.findByActivityIdAndDirection(activityId, 1))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.skuId()).isEqualTo(skuId);
                    assertThat(row.quantity()).isEqualTo(5);
                });
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM inv_stock_flow "
                + "WHERE biz_no = 'ALLOC:9002:7103'", Integer.class)).isEqualTo(1);
        assertThat(allocationService.findSeckillReservation(activityId))
                .get()
                .satisfies(reservation -> assertThat(reservation.items())
                        .containsExactly(new SeckillStockReserveItem(skuId, 5)));
    }

    @Test
    void shouldConflictWhenRetryChangesQuantity() {
        long activityId = 9003L;
        long skuId = 7104L;
        productSkus.upsert(skuId, "conflict", new BigDecimal("1.00"));
        stocks.setStock(skuId, 10);

        transactions.execute(status -> {
            allocationService.reserveForSeckill(new SeckillStockReserveCommand(activityId,
                    List.of(new SeckillStockReserveItem(skuId, 5))));
            return null;
        });

        assertThatThrownBy(() -> transactions.execute(status -> {
            allocationService.reserveForSeckill(new SeckillStockReserveCommand(activityId,
                    List.of(new SeckillStockReserveItem(skuId, 6))));
            return null;
        })).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.IDEMPOTENCY_CONFLICT));

        assertThat(stocks.find(skuId).orElseThrow().availableStock()).isEqualTo(5);
        assertThat(allocations.findByActivityIdAndDirection(activityId, 1))
                .singleElement()
                .satisfies(row -> assertThat(row.quantity()).isEqualTo(5));
    }


    @Test
    void shouldAbortReservationIdempotentlyAndRejectLateReserve() {
        long activityId = 9100L;
        long skuId = 7201L;
        productSkus.upsert(skuId, "abort", new BigDecimal("1.00"));
        stocks.setStock(skuId, 10);
        SeckillStockReserveCommand command = new SeckillStockReserveCommand(activityId,
                List.of(new SeckillStockReserveItem(skuId, 4)));

        transactions.execute(status -> {
            allocationService.reserveForSeckill(command);
            return null;
        });
        assertThat(stocks.find(skuId).orElseThrow().availableStock()).isEqualTo(6);

        transactions.execute(status -> {
            allocationService.abortSeckillReservation(activityId);
            return null;
        });
        // 重复中止幂等
        transactions.execute(status -> {
            allocationService.abortSeckillReservation(activityId);
            return null;
        });

        assertThat(stocks.find(skuId).orElseThrow().availableStock()).isEqualTo(10);
        assertThat(allocations.findByActivityIdAndDirection(activityId, 1))
                .singleElement()
                .satisfies(row -> assertThat(row.recycled()).isEqualTo(1));
        assertThat(jdbc.queryForObject(
                "SELECT status FROM seckill_allocation_reservation WHERE activity_id = ?",
                Integer.class, activityId)).isEqualTo(2);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM inv_stock_flow WHERE biz_no = 'ABORT:9100:7201'",
                Integer.class)).isEqualTo(1);

        // 墓碑后迟到的 reserve 必须被拒绝，且不能再扣库存
        assertThatThrownBy(() -> transactions.execute(status -> {
            allocationService.reserveForSeckill(command);
            return null;
        })).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ACTIVITY_NOT_READY));
        assertThat(stocks.find(skuId).orElseThrow().availableStock()).isEqualTo(10);
    }

    @Test
    void shouldReleaseFromSeckillIdempotentlyByBizNo() {
        long activityId = 9200L;
        long skuId = 7301L;
        String bizNo = "RECYCLE:9200:7301";
        stocks.ensureStock(skuId, 5);

        transactions.execute(status -> {
            allocationService.releaseFromSeckill(activityId, skuId, 3, bizNo, "秒杀库存回收");
            return null;
        });
        // 远程重试/半成功后重放同一 bizNo：不能再回补普通库存或重复写流水
        transactions.execute(status -> {
            allocationService.releaseFromSeckill(activityId, skuId, 3, bizNo, "秒杀库存回收");
            return null;
        });

        assertThat(stocks.find(skuId).orElseThrow().availableStock()).isEqualTo(8);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM inv_stock_flow WHERE biz_no = ?",
                Integer.class, bizNo)).isEqualTo(1);
        assertThat(allocations.findByBizNo(bizNo)).isPresent()
                .get()
                .satisfies(row -> {
                    assertThat(row.direction()).isEqualTo(2);
                    assertThat(row.quantity()).isEqualTo(3);
                });

        assertThatThrownBy(() -> transactions.execute(status -> {
            allocationService.releaseFromSeckill(activityId, skuId, 4, bizNo, "秒杀库存回收");
            return null;
        })).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.IDEMPOTENCY_CONFLICT));
        assertThat(stocks.find(skuId).orElseThrow().availableStock()).isEqualTo(8);
    }

    private static void createSchema() {
        jdbc.execute("""
                CREATE TABLE product_sku (
                  sku_id BIGINT UNSIGNED NOT NULL,
                  name VARCHAR(128) NOT NULL,
                  price DECIMAL(10,2) NOT NULL,
                  status TINYINT NOT NULL DEFAULT 1,
                  PRIMARY KEY (sku_id)
                ) ENGINE=InnoDB
                """);
        jdbc.execute("""
                CREATE TABLE inv_stock (
                  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
                  sku_id BIGINT UNSIGNED NOT NULL,
                  available_stock INT NOT NULL,
                  locked_stock INT NOT NULL DEFAULT 0,
                  version INT NOT NULL DEFAULT 0,
                  PRIMARY KEY (id),
                  UNIQUE KEY uk_sku (sku_id)
                ) ENGINE=InnoDB
                """);
        jdbc.execute("""
                CREATE TABLE inv_stock_flow (
                  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
                  sku_id BIGINT UNSIGNED NOT NULL,
                  biz_no VARCHAR(96) NOT NULL,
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
                CREATE TABLE oms_order (
                  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
                  order_no VARCHAR(32) NOT NULL,
                  client_request_id VARCHAR(64) NOT NULL,
                  user_id BIGINT UNSIGNED NOT NULL,
                  source TINYINT NOT NULL DEFAULT 1,
                  total_amount DECIMAL(10,2) NOT NULL,
                  pay_amount DECIMAL(10,2) NOT NULL,
                  status TINYINT NOT NULL DEFAULT 0,
                  expire_time DATETIME(3) NOT NULL,
                  pay_time DATETIME(3) NULL,
                  cancel_time DATETIME(3) NULL,
                  PRIMARY KEY (id),
                  UNIQUE KEY uk_order_no (order_no),
                  UNIQUE KEY uk_user_client_request (user_id, client_request_id)
                ) ENGINE=InnoDB
                """);
        jdbc.execute("""
                CREATE TABLE oms_order_item (
                  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
                  order_no VARCHAR(32) NOT NULL,
                  sku_id BIGINT UNSIGNED NOT NULL,
                  quantity INT NOT NULL,
                  unit_price DECIMAL(10,2) NOT NULL,
                  PRIMARY KEY (id),
                  UNIQUE KEY uk_order_sku (order_no, sku_id)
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
        jdbc.execute("""
                CREATE TABLE seckill_allocation_reservation (
                  activity_id BIGINT UNSIGNED NOT NULL,
                  status TINYINT NOT NULL,
                  version INT NOT NULL DEFAULT 0,
                  PRIMARY KEY (activity_id)
                ) ENGINE=InnoDB
                """);
    }
}
