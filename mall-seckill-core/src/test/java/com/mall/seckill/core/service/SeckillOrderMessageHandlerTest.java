package com.mall.seckill.core.service;

import com.mall.seckill.core.entity.SeckillOrder;
import com.mall.seckill.core.exception.PermanentMessageException;
import com.mall.seckill.core.exception.SeckillLockBusyException;
import com.mall.seckill.core.exception.StockInconsistentException;
import com.mall.seckill.core.mq.SeckillOrderMessage;
import com.mall.seckill.core.redis.RedisDistributedLock;
import com.mall.seckill.core.redis.SeckillKeyBuilder;
import com.mall.seckill.core.redis.SeckillLuaExecutor;
import com.mall.seckill.core.redis.SeckillStateStore;
import com.mall.seckill.core.repository.SeckillOrderRepository;
import com.mall.seckill.core.state.SeckillStateStatus;
import com.mall.seckill.core.state.StateSnapshot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SeckillOrderMessageHandlerTest {

    private static final long ACTIVITY_ID = 1001L;
    private static final long SKU_ID = 2001L;
    private static final long USER_ID = 9L;
    private static final String ATTEMPT = "att-1";
    private static final SeckillOrderMessage MESSAGE =
            new SeckillOrderMessage(ATTEMPT, ACTIVITY_ID, SKU_ID, USER_ID, 1);

    @Mock
    private SeckillOrderRepository orderRepository;
    @Mock
    private SeckillOrderTxService txService;
    @Mock
    private SeckillLuaExecutor luaExecutor;
    @Mock
    private SeckillStateStore stateStore;
    @Mock
    private RedisDistributedLock lock;

    private SeckillOrderMessageHandler handler;

    @BeforeEach
    void setUp() {
        handler = new SeckillOrderMessageHandler(orderRepository, txService, luaExecutor, stateStore,
                new SeckillKeyBuilder(), lock);
        lenient().when(lock.tryLock(anyString(), anyString())).thenReturn(true);
    }

    @Test
    void shouldDropMessageWhenStateIsSuccess() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(new StateSnapshot(SeckillStateStatus.SUCCESS, ATTEMPT, "S-1")));

        handler.handle(MESSAGE);

        verify(stateStore).zremPending(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT);
        verifyNoInteractions(txService, orderRepository);
    }

    @Test
    void shouldDropMessageWhenStateIsFailed() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(new StateSnapshot(SeckillStateStatus.FAILED, ATTEMPT, null)));

        handler.handle(MESSAGE);

        verify(stateStore).zremPending(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT);
        verifyNoInteractions(txService, orderRepository);
    }

    @Test
    void shouldDropStaleAttempt() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(new StateSnapshot(SeckillStateStatus.PENDING, "new-attempt", null)));

        handler.handle(MESSAGE);

        verify(stateStore).zremPending(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT);
        verifyNoInteractions(txService, orderRepository);
    }

    @Test
    void shouldMarkSuccessWhenActiveOrderAlreadyExists() {
        SeckillOrder order = order(0);
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(new StateSnapshot(SeckillStateStatus.PENDING, ATTEMPT, null)));
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(order));
        when(luaExecutor.markSuccess(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "S-1")).thenReturn(true);

        handler.handle(MESSAGE);

        verify(luaExecutor).markSuccess(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "S-1");
        verify(stateStore).zremPending(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT);
        verifyNoInteractions(txService);
    }

    @Test
    void shouldCreateOrderAndMarkSuccess() {
        SeckillOrder order = order(0);
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.empty());
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.empty());
        when(txService.create(MESSAGE)).thenReturn(order);
        when(luaExecutor.markSuccess(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "S-1")).thenReturn(true);

        handler.handle(MESSAGE);

        verify(txService).create(MESSAGE);
        verify(luaExecutor).markSuccess(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "S-1");
        verify(stateStore).zremPending(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT);
    }

    @Test
    void shouldMarkFailedWhenDbStockInconsistent() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.empty());
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.empty());
        when(txService.create(MESSAGE)).thenThrow(new StockInconsistentException("drift"));
        when(luaExecutor.markFailed(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT)).thenReturn(true);

        handler.handle(MESSAGE);

        verify(luaExecutor).markFailed(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT);
        verify(stateStore).zremPending(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT);
    }

    @Test
    void shouldMarkFailedOnPermanentFailure() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.empty());
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.empty());
        when(txService.create(MESSAGE)).thenThrow(new PermanentMessageException("SKU_NOT_FOUND"));
        when(luaExecutor.markFailed(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT)).thenReturn(true);

        handler.handle(MESSAGE);

        verify(luaExecutor).markFailed(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT);
        verify(stateStore).zremPending(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT);
    }

    @Test
    void shouldNotCreateOrderTwiceForCancelledOrderState() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(new StateSnapshot(SeckillStateStatus.CANCELLED, ATTEMPT, "S-1")));

        handler.handle(MESSAGE);

        verify(txService, never()).create(any());
        verify(stateStore).zremPending(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT);
    }

    @Test
    void shouldDropProcessedAttemptBeforeLock() {
        when(stateStore.isProcessed(ACTIVITY_ID, SKU_ID, ATTEMPT)).thenReturn(true);

        handler.handle(MESSAGE);

        verify(stateStore).zremPending(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT);
        verify(stateStore, never()).get(ACTIVITY_ID, SKU_ID, USER_ID);
        verifyNoInteractions(txService, orderRepository, lock);
    }

    @Test
    void shouldTreatStockConflictAsSuccessWhenActiveOrderExists() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.empty());
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(order(0)));
        when(txService.create(MESSAGE)).thenThrow(new StockInconsistentException("drift"));
        when(luaExecutor.markSuccess(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "S-1")).thenReturn(true);

        handler.handle(MESSAGE);

        verify(luaExecutor).markSuccess(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "S-1");
        verify(luaExecutor, never()).markFailed(anyLong(), anyLong(), anyLong(), anyString());
        verify(stateStore).zremPending(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT);
    }

    @Test
    void shouldTreatDuplicateKeyAsSuccessWhenActiveOrderExists() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.empty());
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(order(0)));
        when(txService.create(MESSAGE)).thenThrow(new DuplicateKeyException("dup"));
        when(luaExecutor.markSuccess(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "S-1")).thenReturn(true);

        handler.handle(MESSAGE);

        verify(luaExecutor).markSuccess(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "S-1");
        verify(stateStore).zremPending(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT);
    }

    @Test
    void shouldRetryWhenLockBusy() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.empty());
        when(lock.tryLock(anyString(), anyString())).thenReturn(false);

        assertThatThrownBy(() -> handler.handle(MESSAGE))
                .isInstanceOf(SeckillLockBusyException.class);

        verifyNoInteractions(txService, orderRepository);
        verify(lock, never()).unlock(anyString(), anyString());
    }

    private static SeckillOrder order(int status) {
        return new SeckillOrder(1L, "S-1", ATTEMPT, ACTIVITY_ID, SKU_ID, USER_ID, 1,
                new BigDecimal("9.90"), new BigDecimal("9.90"), status, LocalDateTime.now().plusMinutes(15));
    }
}
