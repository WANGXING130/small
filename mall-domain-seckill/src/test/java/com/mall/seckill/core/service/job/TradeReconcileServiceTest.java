package com.mall.seckill.core.service.job;

import com.mall.seckill.core.entity.SeckillActivity;
import com.mall.seckill.core.entity.SeckillSku;
import com.mall.seckill.core.entity.SeckillStock;
import com.mall.seckill.core.entity.TradeReconcileResult;
import com.mall.seckill.core.properties.SeckillProperties;
import com.mall.seckill.core.redis.SeckillKeyBuilder;
import com.mall.seckill.core.redis.SeckillStateStore;
import com.mall.seckill.core.repository.SeckillActivityRepository;
import com.mall.seckill.core.repository.SeckillSkuRepository;
import com.mall.seckill.core.repository.SeckillStockRepository;
import com.mall.seckill.core.state.SeckillStateStatus;
import com.mall.seckill.core.state.StateSnapshot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.ZSetOperations;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TradeReconcileServiceTest {

    private static final long ACTIVITY_ID = 1001L;
    private static final long SKU_ID = 2001L;
    private static final String STOCK_KEY = "seckill:stock:{1001:2001}";
    private static final String PENDING_KEY = "seckill:pending:{1001:2001}";

    @Mock
    private SeckillActivityRepository activityRepository;
    @Mock
    private SeckillSkuRepository skuRepository;
    @Mock
    private SeckillStockRepository stockRepository;
    @Mock
    private SeckillStateStore stateStore;
    @Mock
    private StringRedisTemplate redis;
    @Mock
    private ValueOperations<String, String> valueOps;
    @Mock
    private ZSetOperations<String, String> zSetOps;

    private final SeckillProperties properties = new SeckillProperties();
    private TradeReconcileService service;

    @BeforeEach
    void setUp() {
        service = new TradeReconcileService(activityRepository, skuRepository, stockRepository,
                stateStore, redis, new SeckillKeyBuilder(), properties);
        lenient().when(activityRepository.findCompensatableAfter(any(LocalDateTime.class), anyLong(), anyInt()))
                .thenReturn(List.of(activity()));
        lenient().when(skuRepository.findByActivityId(ACTIVITY_ID)).thenReturn(List.of(sku()));
    }

    @Test
    void shouldReportNoAnomalyWhenStockMatches() {
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(STOCK_KEY)).thenReturn("5");
        when(stockRepository.find(ACTIVITY_ID, SKU_ID))
                .thenReturn(Optional.of(new SeckillStock(1L, ACTIVITY_ID, SKU_ID, 5, 5)));
        when(redis.opsForZSet()).thenReturn(zSetOps);
        when(zSetOps.rangeByScore(eq(PENDING_KEY), anyDouble(), anyDouble(), anyLong(), anyLong()))
                .thenReturn(Set.of());

        TradeReconcileResult result = service.reconcile(10);

        assertThat(result.activities()).isEqualTo(1);
        assertThat(result.anomalies()).isZero();
    }

    @Test
    void shouldReportStockMismatch() {
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(STOCK_KEY)).thenReturn("6");
        when(stockRepository.find(ACTIVITY_ID, SKU_ID))
                .thenReturn(Optional.of(new SeckillStock(1L, ACTIVITY_ID, SKU_ID, 5, 5)));
        when(redis.opsForZSet()).thenReturn(zSetOps);
        when(zSetOps.rangeByScore(eq(PENDING_KEY), anyDouble(), anyDouble(), anyLong(), anyLong()))
                .thenReturn(Set.of());

        TradeReconcileResult result = service.reconcile(10);

        assertThat(result.anomalies()).isEqualTo(1);
    }

    @Test
    void shouldReportMissingRedisStockForActiveActivity() {
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(STOCK_KEY)).thenReturn(null);
        when(stockRepository.find(ACTIVITY_ID, SKU_ID))
                .thenReturn(Optional.of(new SeckillStock(1L, ACTIVITY_ID, SKU_ID, 5, 5)));
        when(redis.opsForZSet()).thenReturn(zSetOps);
        when(zSetOps.rangeByScore(eq(PENDING_KEY), anyDouble(), anyDouble(), anyLong(), anyLong()))
                .thenReturn(Set.of());

        TradeReconcileResult result = service.reconcile(10);

        assertThat(result.anomalies()).isEqualTo(1);
    }

    @Test
    void shouldReportStalePending() {
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(STOCK_KEY)).thenReturn("4");
        when(stockRepository.find(ACTIVITY_ID, SKU_ID))
                .thenReturn(Optional.of(new SeckillStock(1L, ACTIVITY_ID, SKU_ID, 4, 6)));
        when(redis.opsForZSet()).thenReturn(zSetOps);
        when(zSetOps.rangeByScore(eq(PENDING_KEY), anyDouble(), anyDouble(), anyLong(), anyLong()))
                .thenReturn(Set.of("9:att-1"));
        when(stateStore.get(ACTIVITY_ID, SKU_ID, 9L))
                .thenReturn(Optional.of(new StateSnapshot(SeckillStateStatus.PENDING, null, "att-1")));

        TradeReconcileResult result = service.reconcile(10);

        assertThat(result.anomalies()).isEqualTo(1);
    }

    private static SeckillActivity activity() {
        LocalDateTime now = LocalDateTime.now();
        return new SeckillActivity(ACTIVITY_ID, "test", now.minusMinutes(1), now.plusMinutes(30),
                2, 2, 900, true);
    }

    private static SeckillSku sku() {
        return new SeckillSku(1L, ACTIVITY_ID, SKU_ID, new BigDecimal("9.90"), 10, 1, 1);
    }
}
