package com.mall.seckill.core.service.api;

import com.mall.seckill.core.service.base.SeckillAttemptClaimService;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.seckill.api.dto.CreateSeckillOrderRequest;
import com.mall.seckill.api.dto.CreateSeckillOrderResponse;
import com.mall.seckill.api.dto.SeckillResultResponse;
import com.mall.seckill.core.entity.SeckillAttempt;
import com.mall.seckill.core.entity.SeckillOrder;
import com.mall.seckill.core.mq.SeckillMessagePublisher;
import com.mall.seckill.core.properties.SeckillProperties;
import com.mall.seckill.core.redis.SeckillLuaExecutor;
import com.mall.seckill.core.redis.SeckillStateStore;
import com.mall.seckill.core.repository.SeckillOrderRepository;
import com.mall.seckill.core.redis.SeckillActivityGuard;
import com.mall.seckill.core.redis.SeckillActivityGuard.ActivityWindow;
import com.mall.seckill.core.state.SeckillStateStatus;
import com.mall.seckill.core.state.StateSnapshot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SeckillOrderApplicationServiceTest {

    private static final long ACTIVITY_ID = 1001L;
    private static final long SKU_ID = 2001L;
    private static final long USER_ID = 9L;

    @Mock
    private SeckillTokenService tokenService;
    @Mock
    private SeckillActivityGuard activityGuard;
    @Mock
    private SeckillStateStore stateStore;
    @Mock
    private SeckillLuaExecutor luaExecutor;
    @Mock
    private SeckillMessagePublisher publisher;
    @Mock
    private SeckillOrderRepository orderRepository;
    @Mock
    private SeckillAttemptClaimService attemptClaimService;

    private final SeckillProperties properties = new SeckillProperties();
    private final CreateSeckillOrderRequest request =
            new CreateSeckillOrderRequest(ACTIVITY_ID, SKU_ID, 1, "token-1");

    private SeckillOrderApplicationService service;

    @BeforeEach
    void setUp() {
        service = new SeckillOrderApplicationService(tokenService, activityGuard, stateStore,
                luaExecutor, publisher, orderRepository, properties, attemptClaimService);
    }

    @Test
    void shouldDeductAndPublishForNewAttempt() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.empty());
        when(activityGuard.requireOpen(ACTIVITY_ID)).thenReturn(window(true));
        when(luaExecutor.deduct(eq(ACTIVITY_ID), eq(SKU_ID), eq(USER_ID), anyString(), anyLong(), anyLong(), eq(true)))
                .thenAnswer(invocation -> "PENDING:" + invocation.getArgument(3));

        CreateSeckillOrderResponse response = service.create(USER_ID, request);

        assertThat(response.status()).isEqualTo("PENDING");
        assertThat(response.orderNo()).isNull();
        verify(tokenService).validate(USER_ID, ACTIVITY_ID, SKU_ID, "token-1");
        verify(publisher).publish(any());
    }

    @Test
    void shouldReturnExistingPendingWithoutTokenOrPublish() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(new StateSnapshot(SeckillStateStatus.PENDING, null)));

        CreateSeckillOrderResponse response = service.create(USER_ID, request);

        assertThat(response.status()).isEqualTo("PENDING");
        verifyNoInteractions(tokenService, activityGuard, luaExecutor, publisher);
    }

    @Test
    void shouldReturnExistingSuccess() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(new StateSnapshot(SeckillStateStatus.SUCCESS, "S-1")));

        CreateSeckillOrderResponse response = service.create(USER_ID, request);

        assertThat(response.status()).isEqualTo("SUCCESS");
        assertThat(response.orderNo()).isEqualTo("S-1");
        verifyNoInteractions(tokenService, activityGuard, luaExecutor, publisher);
    }

    @Test
    void shouldReturnDbCancelledWhenRedisStateStillSuccessOnCreate() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(new StateSnapshot(SeckillStateStatus.SUCCESS, "S-1")));
        when(orderRepository.findByOrderNo("S-1")).thenReturn(Optional.of(order(2)));
        when(luaExecutor.markCancelled(ACTIVITY_ID, SKU_ID, USER_ID, "att-1", "S-1"))
                .thenReturn(true);

        CreateSeckillOrderResponse response = service.create(USER_ID, request);

        assertThat(response.status()).isEqualTo("CANCELLED");
        assertThat(response.orderNo()).isEqualTo("S-1");
        verify(luaExecutor).markCancelled(ACTIVITY_ID, SKU_ID, USER_ID, "att-1", "S-1");
        verifyNoInteractions(tokenService, activityGuard, publisher);
    }

    @Test
    void shouldRejectSoldOut() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.empty());
        when(activityGuard.requireOpen(ACTIVITY_ID)).thenReturn(window(true));
        when(luaExecutor.deduct(eq(ACTIVITY_ID), eq(SKU_ID), eq(USER_ID), anyString(), anyLong(), anyLong(), eq(true)))
                .thenReturn("SOLD_OUT");

        assertThatThrownBy(() -> service.create(USER_ID, request))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SOLD_OUT));

        verifyNoInteractions(publisher);
    }

    @Test
    void shouldKeepPendingWhenPublishFails() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.empty());
        when(activityGuard.requireOpen(ACTIVITY_ID)).thenReturn(window(true));
        when(luaExecutor.deduct(eq(ACTIVITY_ID), eq(SKU_ID), eq(USER_ID), anyString(), anyLong(), anyLong(), eq(true)))
                .thenAnswer(invocation -> "PENDING:" + invocation.getArgument(3));
        doThrow(new IllegalStateException("mq down")).when(publisher).publish(any());

        CreateSeckillOrderResponse response = service.create(USER_ID, request);

        assertThat(response.status()).isEqualTo("PENDING");
        verify(luaExecutor, never()).markFailed(anyLong(), anyLong(), anyLong(), anyString());
    }

    @Test
    void shouldRetryWhenFailedAndWindowOpen() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(new StateSnapshot(SeckillStateStatus.FAILED, null)));
        when(activityGuard.getWindow(ACTIVITY_ID)).thenReturn(Optional.of(window(true)));
        when(activityGuard.requireOpen(ACTIVITY_ID)).thenReturn(window(true));
        when(luaExecutor.deduct(eq(ACTIVITY_ID), eq(SKU_ID), eq(USER_ID), anyString(), anyLong(), anyLong(), eq(true)))
                .thenAnswer(invocation -> "PENDING:" + invocation.getArgument(3));

        CreateSeckillOrderResponse response = service.create(USER_ID, request);

        assertThat(response.status()).isEqualTo("PENDING");
        verify(tokenService).validate(USER_ID, ACTIVITY_ID, SKU_ID, "token-1");
        verify(publisher).publish(any());
    }

    @Test
    void shouldNotRetryCancelledWhenQuotaNotReleased() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(new StateSnapshot(SeckillStateStatus.CANCELLED, "S-1")));
        when(activityGuard.getWindow(ACTIVITY_ID)).thenReturn(Optional.of(window(false)));

        CreateSeckillOrderResponse response = service.create(USER_ID, request);

        assertThat(response.status()).isEqualTo("CANCELLED");
        assertThat(response.orderNo()).isEqualTo("S-1");
        verifyNoInteractions(tokenService, luaExecutor, publisher);
    }

    @Test
    void shouldRetryCancelledWhenQuotaReleased() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(new StateSnapshot(SeckillStateStatus.CANCELLED, "S-1")));
        when(activityGuard.getWindow(ACTIVITY_ID)).thenReturn(Optional.of(window(true)));
        when(activityGuard.requireOpen(ACTIVITY_ID)).thenReturn(window(true));
        when(luaExecutor.deduct(eq(ACTIVITY_ID), eq(SKU_ID), eq(USER_ID), anyString(), anyLong(), anyLong(), eq(true)))
                .thenAnswer(invocation -> "PENDING:" + invocation.getArgument(3));

        CreateSeckillOrderResponse response = service.create(USER_ID, request);

        assertThat(response.status()).isEqualTo("PENDING");
        verify(publisher).publish(any());
    }

    @Test
    void shouldRejectQuantityGreaterThanOne() {
        CreateSeckillOrderRequest invalid =
                new CreateSeckillOrderRequest(ACTIVITY_ID, SKU_ID, 2, "token-1");

        assertThatThrownBy(() -> service.create(USER_ID, invalid))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.PARAM_ERROR));

        verifyNoInteractions(stateStore, tokenService, luaExecutor, publisher);
    }

    @Test
    void shouldQueryFromStateAndDb() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(new StateSnapshot(SeckillStateStatus.SUCCESS, "S-1")));
        when(orderRepository.findByOrderNo("S-1")).thenReturn(Optional.of(order(0)));

        SeckillResultResponse response = service.query(USER_ID, ACTIVITY_ID, SKU_ID);

        assertThat(response.status()).isEqualTo("SUCCESS");
        assertThat(response.orderNo()).isEqualTo("S-1");
        verifyNoInteractions(luaExecutor);
    }

    @Test
    void shouldNotQueryDbForFailedState() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(new StateSnapshot(SeckillStateStatus.FAILED, null)));

        SeckillResultResponse response = service.query(USER_ID, ACTIVITY_ID, SKU_ID);

        assertThat(response.status()).isEqualTo("FAILED");
        verifyNoInteractions(orderRepository, luaExecutor);
    }

    @Test
    void shouldPreferDbCancelledOverStaleRedisSuccess() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(new StateSnapshot(SeckillStateStatus.SUCCESS, "S-1")));
        when(orderRepository.findByOrderNo("S-1")).thenReturn(Optional.of(order(2)));
        when(luaExecutor.markCancelled(ACTIVITY_ID, SKU_ID, USER_ID, "att-1", "S-1"))
                .thenReturn(true);

        SeckillResultResponse response = service.query(USER_ID, ACTIVITY_ID, SKU_ID);

        assertThat(response.status()).isEqualTo("CANCELLED");
        assertThat(response.orderNo()).isEqualTo("S-1");
        verify(luaExecutor).markCancelled(ACTIVITY_ID, SKU_ID, USER_ID, "att-1", "S-1");
    }

    @Test
    void shouldPreferDbRefundedOverStaleRedisSuccess() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(new StateSnapshot(SeckillStateStatus.SUCCESS, "S-1")));
        when(orderRepository.findByOrderNo("S-1")).thenReturn(Optional.of(order(3)));
        when(luaExecutor.markRefunded(ACTIVITY_ID, SKU_ID, USER_ID, "att-1", "S-1"))
                .thenReturn(true);

        SeckillResultResponse response = service.query(USER_ID, ACTIVITY_ID, SKU_ID);

        assertThat(response.status()).isEqualTo("REFUNDED");
        assertThat(response.orderNo()).isEqualTo("S-1");
        verify(luaExecutor).markRefunded(ACTIVITY_ID, SKU_ID, USER_ID, "att-1", "S-1");
    }

    @Test
    void shouldRepairStalePendingFromDb() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(new StateSnapshot(SeckillStateStatus.PENDING, null, "att-1")));
        when(stateStore.pendingScore(ACTIVITY_ID, SKU_ID, USER_ID, "att-1"))
                .thenReturn(Optional.of(0L));
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(order(0)));
        when(luaExecutor.markSuccess(ACTIVITY_ID, SKU_ID, USER_ID, "att-1", "S-1")).thenReturn(true);

        SeckillResultResponse response = service.query(USER_ID, ACTIVITY_ID, SKU_ID);

        assertThat(response.status()).isEqualTo("SUCCESS");
        assertThat(response.orderNo()).isEqualTo("S-1");
        verify(luaExecutor).markSuccess(ACTIVITY_ID, SKU_ID, USER_ID, "att-1", "S-1");
    }

    @Test
    void shouldNotFailOnLegacyPendingWithoutAttempt() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(new StateSnapshot(SeckillStateStatus.PENDING, null, null)));
        when(stateStore.pendingScore(ACTIVITY_ID, SKU_ID, USER_ID, null))
                .thenReturn(Optional.empty());
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(order(0)));

        SeckillResultResponse response = service.query(USER_ID, ACTIVITY_ID, SKU_ID);

        assertThat(response.status()).isEqualTo("SUCCESS");
        assertThat(response.orderNo()).isEqualTo("S-1");
        verifyNoInteractions(luaExecutor);
    }

    @Test
    void shouldSupersedeStalePendingWhenActiveOrderBelongsToAnotherAttempt() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(new StateSnapshot(SeckillStateStatus.PENDING, null, "att-1")));
        when(stateStore.pendingScore(ACTIVITY_ID, SKU_ID, USER_ID, "att-1"))
                .thenReturn(Optional.of(0L));
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(order(0, "att-old")));
        when(luaExecutor.supersede(ACTIVITY_ID, SKU_ID, USER_ID, "att-1", "SUCCESS:S-1"))
                .thenReturn(true);

        SeckillResultResponse response = service.query(USER_ID, ACTIVITY_ID, SKU_ID);

        assertThat(response.status()).isEqualTo("SUCCESS");
        assertThat(response.orderNo()).isEqualTo("S-1");
        verify(luaExecutor).supersede(ACTIVITY_ID, SKU_ID, USER_ID, "att-1", "SUCCESS:S-1");
        verify(luaExecutor, never()).markSuccess(ACTIVITY_ID, SKU_ID, USER_ID, "att-1", "S-1");
    }

    @Test
    void shouldFallbackToDbWhenStateMissing() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.empty());
        when(orderRepository.findLatestByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(order(2)));

        SeckillResultResponse response = service.query(USER_ID, ACTIVITY_ID, SKU_ID);

        assertThat(response.status()).isEqualTo("CANCELLED");
        assertThat(response.orderNo()).isEqualTo("S-1");
    }

    @Test
    void shouldConvergeQueryFromFailedAttempt() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(new StateSnapshot(SeckillStateStatus.PENDING, null, "att-1")));
        when(stateStore.pendingScore(ACTIVITY_ID, SKU_ID, USER_ID, "att-1"))
                .thenReturn(Optional.of(0L));
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.empty());
        when(attemptClaimService.find("att-1"))
                .thenReturn(Optional.of(attempt(SeckillAttempt.STATUS_FAILED, null)));
        when(luaExecutor.markFailed(ACTIVITY_ID, SKU_ID, USER_ID, "att-1")).thenReturn(true);

        SeckillResultResponse response = service.query(USER_ID, ACTIVITY_ID, SKU_ID);

        assertThat(response.status()).isEqualTo("FAILED");
        verify(luaExecutor).markFailed(ACTIVITY_ID, SKU_ID, USER_ID, "att-1");
    }

    @Test
    void shouldSupersedeFailedAttemptWhenActiveOrderBelongsToAnotherAttempt() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(new StateSnapshot(SeckillStateStatus.PENDING, null, "att-1")));
        // 未到 pending 超时，跳过读修复，直接进入 attempt 收敛
        when(stateStore.pendingScore(ACTIVITY_ID, SKU_ID, USER_ID, "att-1"))
                .thenReturn(Optional.of(System.currentTimeMillis()));
        when(attemptClaimService.find("att-1"))
                .thenReturn(Optional.of(attempt(SeckillAttempt.STATUS_FAILED, null)));
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(order(0, "att-old")));
        when(luaExecutor.supersede(ACTIVITY_ID, SKU_ID, USER_ID, "att-1", "SUCCESS:S-1"))
                .thenReturn(true);

        SeckillResultResponse response = service.query(USER_ID, ACTIVITY_ID, SKU_ID);

        assertThat(response.status()).isEqualTo("SUCCESS");
        verify(luaExecutor).supersede(ACTIVITY_ID, SKU_ID, USER_ID, "att-1", "SUCCESS:S-1");
        verify(luaExecutor, never()).markSuccess(ACTIVITY_ID, SKU_ID, USER_ID, "att-1", "S-1");
        verify(luaExecutor, never()).markFailed(ACTIVITY_ID, SKU_ID, USER_ID, "att-1");
    }

    @Test
    void shouldConvergeQueryFromOrderedAttemptWithCancelledOrder() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(new StateSnapshot(SeckillStateStatus.PENDING, null, "att-1")));
        when(stateStore.pendingScore(ACTIVITY_ID, SKU_ID, USER_ID, "att-1"))
                .thenReturn(Optional.of(0L));
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.empty());
        when(attemptClaimService.find("att-1"))
                .thenReturn(Optional.of(attempt(SeckillAttempt.STATUS_ORDERED, "S-1")));
        when(orderRepository.findByOrderNo("S-1")).thenReturn(Optional.of(order(2)));
        when(luaExecutor.markCancelled(ACTIVITY_ID, SKU_ID, USER_ID, "att-1", "S-1"))
                .thenReturn(true);

        SeckillResultResponse response = service.query(USER_ID, ACTIVITY_ID, SKU_ID);

        assertThat(response.status()).isEqualTo("CANCELLED");
        verify(luaExecutor).markCancelled(ACTIVITY_ID, SKU_ID, USER_ID, "att-1", "S-1");
    }

    @Test
    void shouldConvergeQueryFromOrderedAttemptWithRefundedOrder() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(new StateSnapshot(SeckillStateStatus.PENDING, null, "att-1")));
        when(stateStore.pendingScore(ACTIVITY_ID, SKU_ID, USER_ID, "att-1"))
                .thenReturn(Optional.of(0L));
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.empty());
        when(attemptClaimService.find("att-1"))
                .thenReturn(Optional.of(attempt(SeckillAttempt.STATUS_ORDERED, "S-1")));
        when(orderRepository.findByOrderNo("S-1")).thenReturn(Optional.of(order(3)));
        when(luaExecutor.markRefunded(ACTIVITY_ID, SKU_ID, USER_ID, "att-1", "S-1"))
                .thenReturn(true);

        SeckillResultResponse response = service.query(USER_ID, ACTIVITY_ID, SKU_ID);

        assertThat(response.status()).isEqualTo("REFUNDED");
        verify(luaExecutor).markRefunded(ACTIVITY_ID, SKU_ID, USER_ID, "att-1", "S-1");
    }

    @Test
    void shouldReturnFailedWhenCreateSeesFailedAttempt() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(new StateSnapshot(SeckillStateStatus.PENDING, null, "att-1")));
        when(attemptClaimService.find("att-1"))
                .thenReturn(Optional.of(attempt(SeckillAttempt.STATUS_FAILED, null)));
        when(luaExecutor.markFailed(ACTIVITY_ID, SKU_ID, USER_ID, "att-1")).thenReturn(true);

        CreateSeckillOrderResponse response = service.create(USER_ID, request);

        assertThat(response.status()).isEqualTo("FAILED");
        verifyNoInteractions(tokenService, activityGuard, publisher);
    }

    @Test
    void shouldReturnNoRecordWhenNothingFound() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.empty());
        when(orderRepository.findLatestByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.empty());

        SeckillResultResponse response = service.query(USER_ID, ACTIVITY_ID, SKU_ID);

        assertThat(response.status()).isEqualTo("FAILED");
        assertThat(response.failReason()).isEqualTo("NO_RECORD");
    }

    private static ActivityWindow window(boolean releaseQuota) {
        long now = System.currentTimeMillis();
        return new ActivityWindow(now - 10_000, now + 3_600_000, releaseQuota);
    }

    private static SeckillOrder order(int status) {
        return order(status, "att-1");
    }

    private static SeckillOrder order(int status, String attemptId) {
        return new SeckillOrder(1L, "S-1", attemptId, ACTIVITY_ID, SKU_ID, USER_ID, 1,
                new BigDecimal("9.90"), new BigDecimal("9.90"), status, LocalDateTime.now());
    }

    private static SeckillAttempt attempt(int status, String orderNo) {
        return new SeckillAttempt("att-1", ACTIVITY_ID, SKU_ID, USER_ID, status, orderNo,
                LocalDateTime.now());
    }
}
