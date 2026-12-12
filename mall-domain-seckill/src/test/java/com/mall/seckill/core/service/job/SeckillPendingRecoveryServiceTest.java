package com.mall.seckill.core.service.job;

import com.mall.seckill.core.service.base.SeckillAttemptClaimService;

import com.mall.seckill.core.entity.SeckillActivity;
import com.mall.seckill.core.entity.SeckillAttempt;
import com.mall.seckill.core.entity.SeckillOrder;
import com.mall.seckill.core.entity.SeckillSku;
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
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;

import java.math.BigDecimal;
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
import static org.mockito.Mockito.inOrder;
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
    private RedisDistributedLock lock;
    @Mock
    private SeckillAttemptClaimService attemptClaimService;

    private final SeckillProperties properties = new SeckillProperties();
    private SeckillPendingRecoveryService service;

    @BeforeEach
    void setUp() {
        service = new SeckillPendingRecoveryService(redis, new SeckillKeyBuilder(), stateStore,
                luaExecutor, orderRepository, activityRepository, skuRepository, lock,
                properties, attemptClaimService);
        lenient().when(redis.opsForZSet()).thenReturn(zSetOps);
        lenient().when(activityRepository.findCompensatableAfter(any(LocalDateTime.class), anyLong(), anyInt()))
                .thenReturn(List.of(activity()));
        lenient().when(skuRepository.findByActivityId(ACTIVITY_ID)).thenReturn(List.of(sku()));
        lenient().when(zSetOps.rangeByScore(eq(PENDING_KEY), anyDouble(), anyDouble(),
                anyLong(), anyLong())).thenReturn(Set.of(MEMBER));
        lenient().when(lock.tryLock(anyString(), anyString())).thenReturn(true);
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
        when(orderRepository.findByAttemptId(ATTEMPT)).thenReturn(Optional.empty());
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(order(0)));
        when(luaExecutor.markSuccess(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "S-1")).thenReturn(true);

        int handled = service.recover(200);

        assertThat(handled).isEqualTo(1);
        verify(luaExecutor).markSuccess(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "S-1");
        verify(lock).unlock(anyString(), anyString());
    }

    @Test
    void shouldRepairMissingStateAndRestoreStock() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.empty());
        when(orderRepository.findByAttemptId(ATTEMPT)).thenReturn(Optional.empty());
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.empty());
        when(attemptClaimService.claimFailed(ATTEMPT, ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(new SeckillAttemptClaimService.ClaimResult(
                        SeckillAttemptClaimService.Status.FAILED, null));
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
    }

    @Test
    void shouldClaimFailedWhenNoOrderOrAttempt() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.of(PENDING));
        when(orderRepository.findByAttemptId(ATTEMPT)).thenReturn(Optional.empty());
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.empty());
        when(attemptClaimService.find(ATTEMPT)).thenReturn(Optional.empty());
        when(attemptClaimService.claimFailed(ATTEMPT, ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(new SeckillAttemptClaimService.ClaimResult(
                        SeckillAttemptClaimService.Status.FAILED, null));
        when(luaExecutor.markFailed(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT)).thenReturn(true);

        int handled = service.recover(200);

        assertThat(handled).isEqualTo(1);
        verify(luaExecutor).markFailed(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT);
        // claim 必须与消费者共用同一把锁，并在锁内完成
        InOrder inOrder = inOrder(lock, attemptClaimService);
        inOrder.verify(lock).tryLock(anyString(), anyString());
        inOrder.verify(attemptClaimService).claimFailed(ATTEMPT, ACTIVITY_ID, SKU_ID, USER_ID);
        inOrder.verify(lock).unlock(anyString(), anyString());
    }

    @Test
    void shouldMarkSuccessWhenFailureClaimLosesToOrderedAttempt() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.of(PENDING));
        when(orderRepository.findByAttemptId(ATTEMPT)).thenReturn(Optional.empty());
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.empty());
        when(attemptClaimService.find(ATTEMPT)).thenReturn(Optional.empty());
        when(attemptClaimService.claimFailed(ATTEMPT, ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(new SeckillAttemptClaimService.ClaimResult(
                        SeckillAttemptClaimService.Status.ORDERED, "S-1"));
        when(orderRepository.findByOrderNo("S-1")).thenReturn(Optional.of(order(0)));
        when(luaExecutor.markSuccess(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "S-1"))
                .thenReturn(true);

        int handled = service.recover(200);

        assertThat(handled).isEqualTo(1);
        verify(luaExecutor).markSuccess(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "S-1");
        verify(luaExecutor, never()).markFailed(anyLong(), anyLong(), anyLong(), anyString());
    }

    @Test
    void shouldUseExistingFailedAttemptWithoutClaimingAgain() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.of(PENDING));
        when(orderRepository.findByAttemptId(ATTEMPT)).thenReturn(Optional.empty());
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.empty());
        when(attemptClaimService.find(ATTEMPT))
                .thenReturn(Optional.of(attempt(SeckillAttempt.STATUS_FAILED, null)));
        when(luaExecutor.markFailed(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT)).thenReturn(true);

        int handled = service.recover(200);

        assertThat(handled).isEqualTo(1);
        verify(luaExecutor).markFailed(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT);
        verify(attemptClaimService, never()).claimFailed(anyString(), anyLong(), anyLong(), anyLong());
    }

    @Test
    void shouldUseExistingOrderedAttempt() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.of(PENDING));
        when(orderRepository.findByAttemptId(ATTEMPT)).thenReturn(Optional.empty());
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.empty());
        when(attemptClaimService.find(ATTEMPT))
                .thenReturn(Optional.of(attempt(SeckillAttempt.STATUS_ORDERED, "S-1")));
        when(orderRepository.findByOrderNo("S-1")).thenReturn(Optional.of(order(0)));
        when(luaExecutor.markSuccess(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "S-1")).thenReturn(true);

        int handled = service.recover(200);

        assertThat(handled).isEqualTo(1);
        verify(luaExecutor).markSuccess(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "S-1");
        verify(attemptClaimService, never()).claimFailed(anyString(), anyLong(), anyLong(), anyLong());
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
    void shouldKeepMemberWhenPendingLockBusy() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.of(PENDING));
        when(lock.tryLock(anyString(), anyString())).thenReturn(false);

        int handled = service.recover(200);

        assertThat(handled).isZero();
        verifyNoInteractions(orderRepository, attemptClaimService);
        verify(luaExecutor, never()).markFailed(anyLong(), anyLong(), anyLong(), anyString());
    }

    @Test
    void shouldSettleStaleMemberWhenRecheckStateChanged() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(PENDING))
                .thenReturn(Optional.of(new StateSnapshot(SeckillStateStatus.SUCCESS, "S-1")));
        when(orderRepository.findByAttemptId(ATTEMPT)).thenReturn(Optional.of(order(0)));
        when(luaExecutor.repairMissingReservation(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT,
                "SUCCESS:S-1", false)).thenReturn(1);

        int handled = service.recover(200);

        assertThat(handled).isEqualTo(1);
        verify(luaExecutor).repairMissingReservation(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT,
                "SUCCESS:S-1", false);
        verifyNoInteractions(attemptClaimService);
        verify(lock).unlock(anyString(), anyString());
    }

    @Test
    void shouldRestoreOrphanedMemberWhenNewAttemptTookOverState() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(new StateSnapshot(SeckillStateStatus.PENDING, null, "att-2")));
        when(orderRepository.findByAttemptId(ATTEMPT)).thenReturn(Optional.empty());
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.empty());
        when(attemptClaimService.claimFailed(ATTEMPT, ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(new SeckillAttemptClaimService.ClaimResult(
                        SeckillAttemptClaimService.Status.FAILED, null));
        when(luaExecutor.repairMissingReservation(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "", true))
                .thenReturn(1);

        int handled = service.recover(200);

        assertThat(handled).isEqualTo(1);
        // 新 attempt 写入 state 后，旧 member 仍必须回补，不能只 ZREM
        verify(luaExecutor).repairMissingReservation(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "", true);
    }

    @Test
    void shouldRestoreOrphanedMemberWhenActiveOrderBelongsToAnotherAttempt() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.empty());
        when(orderRepository.findByAttemptId(ATTEMPT)).thenReturn(Optional.empty());
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(order(0, "att-old")));
        when(luaExecutor.repairMissingReservation(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT,
                "SUCCESS:S-1", true)).thenReturn(1);

        int handled = service.recover(200);

        assertThat(handled).isEqualTo(1);
        verify(luaExecutor).repairMissingReservation(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT,
                "SUCCESS:S-1", true);
        verify(attemptClaimService, never()).claimFailed(anyString(), anyLong(), anyLong(), anyLong());
    }

    @Test
    void shouldSupersedePendingAttemptWhenActiveOrderBelongsToAnotherAttempt() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.of(PENDING));
        when(orderRepository.findByAttemptId(ATTEMPT)).thenReturn(Optional.empty());
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(order(0, "att-old")));
        when(luaExecutor.supersede(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "SUCCESS:S-1"))
                .thenReturn(true);

        int handled = service.recover(200);

        assertThat(handled).isEqualTo(1);
        verify(luaExecutor).supersede(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "SUCCESS:S-1");
        verify(luaExecutor, never()).markSuccess(anyLong(), anyLong(), anyLong(),
                anyString(), anyString());
    }

    @Test
    void shouldKeepMemberWhenOrderQueryFails() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.of(PENDING));
        when(orderRepository.findByAttemptId(ATTEMPT))
                .thenThrow(new DataAccessResourceFailureException("db down"));

        int handled = service.recover(200);

        assertThat(handled).isZero();
        verify(lock).unlock(anyString(), anyString());
        verify(luaExecutor, never()).markFailed(anyLong(), anyLong(), anyLong(), anyString());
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
        return order(status, ATTEMPT);
    }

    private static SeckillOrder order(int status, String attemptId) {
        return new SeckillOrder(1L, "S-1", attemptId, ACTIVITY_ID, SKU_ID, USER_ID, 1,
                new BigDecimal("9.90"), new BigDecimal("9.90"), status, LocalDateTime.now().plusMinutes(15));
    }

    private static SeckillAttempt attempt(int status, String orderNo) {
        return new SeckillAttempt(ATTEMPT, ACTIVITY_ID, SKU_ID, USER_ID, status, orderNo,
                LocalDateTime.now());
    }
}
