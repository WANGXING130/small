package com.mall.seckill.core.service;

import com.mall.seckill.core.entity.SeckillActivity;
import com.mall.seckill.core.entity.SeckillOrder;
import com.mall.seckill.core.entity.SeckillSku;
import com.mall.seckill.core.mq.SeckillMessagePublisher;
import com.mall.seckill.core.properties.SeckillProperties;
import com.mall.seckill.core.redis.RedisDistributedLock;
import com.mall.seckill.core.redis.SeckillKeyBuilder;
import com.mall.seckill.core.redis.SeckillLuaExecutor;
import com.mall.seckill.core.redis.SeckillStateStore;
import com.mall.seckill.core.repository.SeckillActivityRepository;
import com.mall.seckill.core.repository.SeckillOrderRepository;
import com.mall.seckill.core.repository.SeckillSkuRepository;
import com.mall.seckill.core.state.SeckillStateStatus;
import com.mall.seckill.core.state.StateSnapshot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SeckillPendingRecoveryServiceTest {

    private static final long ACTIVITY_ID = 1001L;
    private static final long SKU_ID = 2001L;
    private static final long USER_ID = 9L;
    private static final String ATTEMPT = "att-1";
    private static final String MEMBER = USER_ID + ":" + ATTEMPT;
    private static final String PENDING_KEY = "seckill:pending:{1001:2001}";
    private static final StateSnapshot PENDING =
            new StateSnapshot(SeckillStateStatus.PENDING, null, ATTEMPT);

    @Mock
    private StringRedisTemplate redis;
    @Mock
    private ZSetOperations<String, String> zSetOps;
    @Mock
    private HashOperations<String, Object, Object> hashOps;
    @Mock
    private SeckillStateStore stateStore;
    @Mock
    private SeckillLuaExecutor luaExecutor;
    @Mock
    private SeckillOrderRepository orderRepository;
    @Mock
    private SeckillActivityRepository activityRepository;
    @Mock
    private SeckillSkuRepository skuRepository;
    @Mock
    private SeckillMessagePublisher publisher;
    @Mock
    private RedisDistributedLock lock;
    @Mock
    private SeckillActivityGuard activityGuard;

    private final SeckillProperties properties = new SeckillProperties();
    private SeckillPendingRecoveryService service;

    @BeforeEach
    void setUp() {
        service = new SeckillPendingRecoveryService(redis, new SeckillKeyBuilder(), stateStore,
                luaExecutor, orderRepository, activityRepository, skuRepository, publisher, lock,
                activityGuard, properties);
        lenient().when(redis.opsForZSet()).thenReturn(zSetOps);
        lenient().when(redis.opsForHash()).thenReturn(hashOps);
        lenient().when(activityRepository.findCompensatableAfter(any(LocalDateTime.class), anyLong(), anyInt()))
                .thenReturn(List.of(activity()));
        lenient().when(skuRepository.findByActivityId(ACTIVITY_ID)).thenReturn(List.of(sku()));
        lenient().when(zSetOps.rangeByScore(eq(PENDING_KEY), anyDouble(), anyDouble(),
                anyLong(), anyLong())).thenReturn(Set.of(MEMBER));
    }

    @Test
    void shouldAdvanceActivityCursorBetweenRounds() {
        properties.getPending().setBatch(1);
        SeckillActivity first = activity();
        SeckillActivity second = activityWithId(2002L);
        when(activityRepository.findCompensatableAfter(any(LocalDateTime.class), eq(0L), eq(1)))
                .thenReturn(List.of(first));
        when(activityRepository.findCompensatableAfter(any(LocalDateTime.class), eq(1001L), eq(1)))
                .thenReturn(List.of(second));
        when(skuRepository.findByActivityId(2002L)).thenReturn(List.of(skuForActivity(2002L)));
        when(zSetOps.rangeByScore(anyString(), anyDouble(), anyDouble(), anyLong(), anyLong()))
                .thenReturn(Set.of());

        service.recover(10);
        service.recover(10);

        verify(activityRepository).findCompensatableAfter(any(LocalDateTime.class), eq(1001L), eq(1));
    }

    @Test
    void shouldMarkSuccessWhenActiveOrderExists() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.of(PENDING));
        when(orderRepository.findByAttemptId(ATTEMPT)).thenReturn(Optional.of(order(0)));
        when(luaExecutor.markSuccess(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "S-1")).thenReturn(true);

        int handled = service.recover(200);

        assertThat(handled).isEqualTo(1);
        verify(luaExecutor).markSuccess(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "S-1");
        verifyNoInteractions(publisher);
    }

    @Test
    void shouldRepairMissingStateAndRestoreStock() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.empty());
        when(orderRepository.findByAttemptId(ATTEMPT)).thenReturn(Optional.empty());
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.empty());
        when(lock.tryLock(anyString(), anyString())).thenReturn(true);
        when(luaExecutor.repairMissingReservation(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "", true))
                .thenReturn(1);

        int handled = service.recover(200);

        assertThat(handled).isEqualTo(1);
        verify(luaExecutor).repairMissingReservation(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "", true);
        verify(lock).unlock(anyString(), anyString());
    }

    @Test
    void shouldRepairMissingStateAsSuccessWhenActiveOrderExists() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.empty());
        when(orderRepository.findByAttemptId(ATTEMPT)).thenReturn(Optional.of(order(0)));
        when(lock.tryLock(anyString(), anyString())).thenReturn(true);
        when(luaExecutor.repairMissingReservation(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT,
                "SUCCESS:S-1", false)).thenReturn(1);

        int handled = service.recover(200);

        assertThat(handled).isEqualTo(1);
        verify(luaExecutor).repairMissingReservation(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT,
                "SUCCESS:S-1", false);
        verify(lock).unlock(anyString(), anyString());
    }

    @Test
    void shouldRepairMissingStateAsCancelledAndRestoreStock() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.empty());
        when(orderRepository.findByAttemptId(ATTEMPT)).thenReturn(Optional.of(order(2)));
        when(lock.tryLock(anyString(), anyString())).thenReturn(true);
        when(luaExecutor.repairMissingReservation(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT,
                "CANCELLED:S-1", true)).thenReturn(1);

        int handled = service.recover(200);

        assertThat(handled).isEqualTo(1);
        verify(luaExecutor).repairMissingReservation(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT,
                "CANCELLED:S-1", true);
    }

    @Test
    void shouldRepairMissingStateAsRefundedWithoutRestoringStock() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.empty());
        when(orderRepository.findByAttemptId(ATTEMPT)).thenReturn(Optional.of(order(3)));
        when(lock.tryLock(anyString(), anyString())).thenReturn(true);
        when(luaExecutor.repairMissingReservation(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT,
                "REFUNDED:S-1", false)).thenReturn(1);

        int handled = service.recover(200);

        assertThat(handled).isEqualTo(1);
        verify(luaExecutor).repairMissingReservation(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT,
                "REFUNDED:S-1", false);
    }

    @Test
    void shouldTransitionPendingToRefundedWithoutRestoringStock() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.of(PENDING));
        when(orderRepository.findByAttemptId(ATTEMPT)).thenReturn(Optional.of(order(3)));
        when(luaExecutor.markRefunded(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "S-1")).thenReturn(true);

        int handled = service.recover(200);

        assertThat(handled).isEqualTo(1);
        verify(luaExecutor).markRefunded(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "S-1");
        verify(luaExecutor, never()).markCancelled(anyLong(), anyLong(), anyLong(),
                anyString(), anyString());
        verifyNoInteractions(publisher);
    }

    @Test
    void shouldKeepMemberWhenRepairLockBusy() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.empty());
        when(lock.tryLock(anyString(), anyString())).thenReturn(false);

        int handled = service.recover(200);

        assertThat(handled).isZero();
        verify(luaExecutor, never()).repairMissingReservation(anyLong(), anyLong(), anyLong(),
                anyString(), anyString(), anyBoolean());
    }

    @Test
    void shouldMarkFailedAfterRetryExhausted() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.of(PENDING));
        when(orderRepository.findByAttemptId(ATTEMPT)).thenReturn(Optional.empty());
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.empty());
        when(lock.tryLock(anyString(), anyString())).thenReturn(true);
        when(hashOps.increment(anyString(), any(), anyLong())).thenReturn(6L);
        when(redis.expire(anyString(), any(Duration.class))).thenReturn(true);
        when(luaExecutor.markFailed(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT)).thenReturn(true);

        int handled = service.recover(200);

        assertThat(handled).isEqualTo(1);
        verify(luaExecutor).markFailed(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT);
        verify(lock).unlock(anyString(), anyString());
        verifyNoInteractions(publisher);
    }

    @Test
    void shouldKeepMemberWhenLockBusy() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.of(PENDING));
        when(orderRepository.findByAttemptId(ATTEMPT)).thenReturn(Optional.empty());
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.empty());
        when(lock.tryLock(anyString(), anyString())).thenReturn(false);

        int handled = service.recover(200);

        assertThat(handled).isZero();
        verify(luaExecutor, never()).markSuccess(anyLong(), anyLong(), anyLong(), anyString(), anyString());
        verify(luaExecutor, never()).markFailed(anyLong(), anyLong(), anyLong(), anyString());
        verifyNoInteractions(publisher);
    }

    private static SeckillActivity activity() {
        return activityWithId(ACTIVITY_ID);
    }

    private static SeckillActivity activityWithId(long activityId) {
        LocalDateTime now = LocalDateTime.now();
        return new SeckillActivity(activityId, "test", now.minusMinutes(1), now.plusMinutes(30),
                2, 2, 900, true);
    }

    private static SeckillSku sku() {
        return new SeckillSku(1L, ACTIVITY_ID, SKU_ID, new BigDecimal("9.90"), 100, 1, 1);
    }

    private static SeckillSku skuForActivity(long activityId) {
        return new SeckillSku(2L, activityId, SKU_ID, new BigDecimal("9.90"), 100, 1, 1);
    }

    private static SeckillOrder order(int status) {
        return new SeckillOrder(1L, "S-1", ATTEMPT, ACTIVITY_ID, SKU_ID, USER_ID, 1,
                new BigDecimal("9.90"), new BigDecimal("9.90"), status, LocalDateTime.now().plusMinutes(15));
    }
}
