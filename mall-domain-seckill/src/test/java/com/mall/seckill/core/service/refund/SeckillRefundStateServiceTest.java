package com.mall.seckill.core.service.refund;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.seckill.api.enums.OrderStatus;
import com.mall.seckill.core.entity.SeckillOrder;
import com.mall.seckill.core.entity.SeckillRefundTask;
import com.mall.infra.properties.PaymentProperties;
import com.mall.seckill.core.redis.RedisDistributedLock;
import com.mall.seckill.core.redis.SeckillKeyBuilder;
import com.mall.seckill.core.redis.SeckillLuaExecutor;
import com.mall.seckill.core.repository.SeckillOrderRepository;
import com.mall.seckill.core.repository.SeckillRefundTaskRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SeckillRefundStateServiceTest {

    private static final String REFUND_NO = "R-1";
    private static final String ORDER_NO = "S-1";
    private static final String ATTEMPT = "att-1";
    private static final long ACTIVITY_ID = 1001L;
    private static final long SKU_ID = 2001L;
    private static final long USER_ID = 9L;
    private static final String LOCK_KEY = "seckill:lock:" + ACTIVITY_ID + ":" + SKU_ID + ":" + USER_ID;

    @Mock
    private SeckillRefundTaskRepository taskRepository;
    @Mock
    private SeckillOrderRepository orderRepository;
    @Mock
    private SeckillLuaExecutor luaExecutor;
    @Mock
    private RedisDistributedLock lock;

    private final SeckillKeyBuilder keys = new SeckillKeyBuilder();
    private final PaymentProperties properties = new PaymentProperties();
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private SeckillRefundStateService service;

    @BeforeEach
    void setUp() {
        service = new SeckillRefundStateService(taskRepository, orderRepository, luaExecutor,
                keys, lock, properties, registry, Runnable::run);
    }

    @Test
    void shouldMarkTaskSuccessWhenRefundStateApplied() {
        when(taskRepository.findByRefundNo(REFUND_NO)).thenReturn(Optional.of(task(0, 0)));
        when(orderRepository.findByOrderNo(ORDER_NO)).thenReturn(Optional.of(order(OrderStatus.REFUNDED)));
        when(lock.tryLock(anyString(), anyString())).thenReturn(true);
        when(luaExecutor.markRefunded(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, ORDER_NO))
                .thenReturn(true);

        assertThat(service.apply(REFUND_NO)).isTrue();

        verify(taskRepository).markSuccess(REFUND_NO);
        verify(lock).unlock(eq(LOCK_KEY), anyString());
    }

    @Test
    void shouldRetryWhenStateCannotBeApplied() {
        properties.setRefundStateMaxAttempts(5);
        properties.setRefundStateBackoffSeconds(30);
        when(taskRepository.findByRefundNo(REFUND_NO)).thenReturn(Optional.of(task(0, 0)));
        when(orderRepository.findByOrderNo(ORDER_NO)).thenReturn(Optional.of(order(OrderStatus.REFUNDED)));
        when(lock.tryLock(anyString(), anyString())).thenReturn(true);
        when(luaExecutor.markRefunded(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, ORDER_NO))
                .thenReturn(false);

        assertThat(service.apply(REFUND_NO)).isFalse();

        verify(taskRepository).incrementAttempt(eq(REFUND_NO), any(LocalDateTime.class),
                eq("STATE_NOT_REFUNDABLE"));
        verify(taskRepository, never()).markSuccess(anyString());
        verify(lock).unlock(eq(LOCK_KEY), anyString());
    }

    @Test
    void shouldMarkDeadWhenMaxAttemptsReached() {
        properties.setRefundStateMaxAttempts(1);
        when(taskRepository.findByRefundNo(REFUND_NO)).thenReturn(Optional.of(task(0, 0)));
        when(orderRepository.findByOrderNo(ORDER_NO)).thenReturn(Optional.of(order(OrderStatus.REFUNDED)));
        when(lock.tryLock(anyString(), anyString())).thenReturn(false);

        assertThat(service.apply(REFUND_NO)).isFalse();

        verify(taskRepository).markFailed(REFUND_NO, "LOCK_BUSY");
        verify(taskRepository, never()).incrementAttempt(anyString(), any(LocalDateTime.class),
                anyString());
    }

    @Test
    void shouldReportRetryWhenLockBusy() {
        when(taskRepository.findByRefundNo(REFUND_NO)).thenReturn(Optional.of(task(0, 0)));
        when(orderRepository.findByOrderNo(ORDER_NO)).thenReturn(Optional.of(order(OrderStatus.REFUNDED)));
        when(lock.tryLock(anyString(), anyString())).thenReturn(false);

        assertThat(service.apply(REFUND_NO)).isFalse();

        verify(taskRepository).incrementAttempt(eq(REFUND_NO), any(LocalDateTime.class),
                eq("LOCK_BUSY"));
        verifyNoInteractions(luaExecutor);
    }

    @Test
    void shouldMarkFailedWhenOrderIsNotRefunded() {
        when(taskRepository.findByRefundNo(REFUND_NO)).thenReturn(Optional.of(task(0, 0)));
        when(orderRepository.findByOrderNo(ORDER_NO)).thenReturn(Optional.of(order(OrderStatus.PAID)));

        assertThat(service.apply(REFUND_NO)).isFalse();

        verify(taskRepository).markFailed(REFUND_NO, "ORDER_NOT_REFUNDED");
        verifyNoInteractions(lock, luaExecutor);
    }

    @Test
    void shouldMarkFailedWhenOrderMissing() {
        when(taskRepository.findByRefundNo(REFUND_NO)).thenReturn(Optional.of(task(0, 0)));
        when(orderRepository.findByOrderNo(ORDER_NO)).thenReturn(Optional.empty());

        assertThat(service.apply(REFUND_NO)).isFalse();

        verify(taskRepository).markFailed(REFUND_NO, "ORDER_NOT_FOUND");
        verifyNoInteractions(lock, luaExecutor);
    }

    @Test
    void shouldRetryDeadTransientTask() {
        when(taskRepository.findDeadRetryable(10)).thenReturn(java.util.List.of(task(2, 5)));
        when(taskRepository.findByRefundNo(REFUND_NO)).thenReturn(Optional.of(task(2, 5)));
        when(orderRepository.findByOrderNo(ORDER_NO)).thenReturn(Optional.of(order(OrderStatus.REFUNDED)));
        when(lock.tryLock(anyString(), anyString())).thenReturn(true);
        when(luaExecutor.markRefunded(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, ORDER_NO))
                .thenReturn(true);

        assertThat(service.retryDead(10)).isEqualTo(1);

        verify(taskRepository).markSuccess(REFUND_NO);
        verify(lock).unlock(eq(LOCK_KEY), anyString());
    }

    @Test
    void shouldKeepDeadTaskWhenRetryCannotApply() {
        when(taskRepository.findDeadRetryable(10)).thenReturn(java.util.List.of(task(2, 5)));
        when(taskRepository.findByRefundNo(REFUND_NO)).thenReturn(Optional.of(task(2, 5)));
        when(orderRepository.findByOrderNo(ORDER_NO)).thenReturn(Optional.of(order(OrderStatus.REFUNDED)));
        when(lock.tryLock(anyString(), anyString())).thenReturn(false);

        assertThat(service.retryDead(10)).isZero();

        verify(taskRepository).markDeadReason(REFUND_NO, "LOCK_BUSY");
        verify(taskRepository, never()).markSuccess(anyString());
        verifyNoInteractions(luaExecutor);
    }

    @Test
    void shouldStopRetryingWhenDeadReasonBecomesPermanent() {
        when(taskRepository.findDeadRetryable(10)).thenReturn(java.util.List.of(task(2, 5)));
        when(taskRepository.findByRefundNo(REFUND_NO)).thenReturn(Optional.of(task(2, 5)));
        when(orderRepository.findByOrderNo(ORDER_NO)).thenReturn(Optional.of(order(OrderStatus.PAID)));

        assertThat(service.retryDead(10)).isZero();

        verify(taskRepository).markDeadReason(REFUND_NO,
                "DEAD_PERMANENT: ORDER_NOT_REFUNDED");
        verify(taskRepository, never()).markSuccess(anyString());
        verifyNoInteractions(lock, luaExecutor);
    }

    @Test
    void shouldRefreshTransientDeadReasonWhenRedisStillFails() {
        when(taskRepository.findDeadRetryable(10)).thenReturn(java.util.List.of(task(2, 5)));
        when(taskRepository.findByRefundNo(REFUND_NO)).thenReturn(Optional.of(task(2, 5)));
        when(orderRepository.findByOrderNo(ORDER_NO)).thenReturn(Optional.of(order(OrderStatus.REFUNDED)));
        when(lock.tryLock(anyString(), anyString())).thenReturn(true);
        when(luaExecutor.markRefunded(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, ORDER_NO))
                .thenThrow(new IllegalStateException("redis down"));

        assertThat(service.retryDead(10)).isZero();

        verify(taskRepository).markDeadReason(eq(REFUND_NO), eq("REDIS_ERROR: redis down"));
        verify(taskRepository, never()).markSuccess(anyString());
        verify(lock).unlock(eq(LOCK_KEY), anyString());
    }

    @Test
    void shouldTreatSucceededTaskAsApplied() {
        when(taskRepository.findByRefundNo(REFUND_NO)).thenReturn(Optional.of(task(1, 3)));

        assertThat(service.apply(REFUND_NO)).isTrue();

        verifyNoInteractions(orderRepository, lock, luaExecutor);
    }

    @Test
    void shouldTreatMissingTaskAsNotApplied() {
        when(taskRepository.findByRefundNo(REFUND_NO)).thenReturn(Optional.empty());

        assertThat(service.apply(REFUND_NO)).isFalse();

        verifyNoInteractions(orderRepository, lock, luaExecutor);
    }

    @Test
    void shouldPersistTaskWhenScheduledOutsideTransaction() {
        when(orderRepository.findByOrderNo(ORDER_NO)).thenReturn(Optional.of(order(OrderStatus.REFUNDED)));
        when(taskRepository.findByRefundNo(REFUND_NO)).thenReturn(Optional.empty());
        when(taskRepository.insertIgnore(REFUND_NO, ORDER_NO, ATTEMPT, ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(1);

        service.schedule(REFUND_NO, ORDER_NO);

        verify(taskRepository).insertIgnore(REFUND_NO, ORDER_NO, ATTEMPT, ACTIVITY_ID, SKU_ID, USER_ID);
        verify(taskRepository, times(2)).findByRefundNo(REFUND_NO);
    }

    @Test
    void shouldApplyTaskAfterTransactionCommit() {
        when(orderRepository.findByOrderNo(ORDER_NO)).thenReturn(Optional.of(order(OrderStatus.REFUNDED)));
        when(taskRepository.findByRefundNo(REFUND_NO)).thenReturn(Optional.empty());
        when(taskRepository.insertIgnore(REFUND_NO, ORDER_NO, ATTEMPT, ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(1);

        TransactionSynchronizationManager.initSynchronization();
        try {
            service.schedule(REFUND_NO, ORDER_NO);

            verify(taskRepository).insertIgnore(REFUND_NO, ORDER_NO, ATTEMPT, ACTIVITY_ID, SKU_ID, USER_ID);
            verify(taskRepository).findByRefundNo(REFUND_NO);

            TransactionSynchronizationManager.getSynchronizations()
                    .forEach(TransactionSynchronization::afterCommit);

            verify(taskRepository, times(2)).findByRefundNo(REFUND_NO);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void shouldTreatDuplicateRefundNoWithSameOrderAsSuccess() {
        when(taskRepository.findByRefundNo(REFUND_NO)).thenReturn(Optional.of(task(1, 0)));

        service.schedule(REFUND_NO, ORDER_NO);

        verify(taskRepository, never()).insertIgnore(anyString(), anyString(), anyString(),
                any(Long.class), any(Long.class), any(Long.class));
        verifyNoInteractions(orderRepository, luaExecutor, lock);
    }

    @Test
    void shouldRejectDuplicateRefundNoBoundToAnotherOrder() {
        SeckillRefundTask existing = new SeckillRefundTask(1L, REFUND_NO, "S-OTHER",
                ATTEMPT, ACTIVITY_ID, SKU_ID, USER_ID, 1, 0, null, null, LocalDateTime.now());
        when(taskRepository.findByRefundNo(REFUND_NO)).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.schedule(REFUND_NO, ORDER_NO))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.IDEMPOTENCY_CONFLICT));
        verifyNoInteractions(orderRepository, luaExecutor, lock);
    }

    @Test
    void shouldCountOnlyAppliedTasksInProcessor() {
        when(taskRepository.findProcessing(10)).thenReturn(java.util.List.of(
                task(0, 3), task("R-DONE", 1, 0)));
        when(taskRepository.findByRefundNo(REFUND_NO)).thenReturn(Optional.empty());
        when(taskRepository.findByRefundNo("R-DONE"))
                .thenReturn(Optional.of(task("R-DONE", 1, 0)));

        assertThat(service.processPending(10)).isEqualTo(1);

        verify(taskRepository).findProcessing(10);
    }

    private static SeckillRefundTask task(int status, int attemptCount) {
        return task(REFUND_NO, status, attemptCount);
    }

    private static SeckillRefundTask task(String refundNo, int status, int attemptCount) {
        return new SeckillRefundTask(1L, refundNo, ORDER_NO, ATTEMPT, ACTIVITY_ID, SKU_ID,
                USER_ID, status, attemptCount, null, null, LocalDateTime.now());
    }

    private static SeckillOrder order(OrderStatus status) {
        return new SeckillOrder(1L, ORDER_NO, ATTEMPT, ACTIVITY_ID, SKU_ID, USER_ID, 1,
                new BigDecimal("9.90"), new BigDecimal("9.90"), status.getCode(),
                LocalDateTime.now().plusMinutes(15));
    }
}
