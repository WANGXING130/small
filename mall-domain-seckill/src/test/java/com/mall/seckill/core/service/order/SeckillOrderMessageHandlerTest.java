package com.mall.seckill.core.service.order;

import com.mall.seckill.core.service.base.OrderNoGenerator;

import com.mall.seckill.core.service.base.SeckillAttemptClaimService;

import com.mall.seckill.core.entity.SeckillOrder;
import com.mall.seckill.core.exception.PermanentMessageException;
import com.mall.seckill.core.message.SeckillOrderMessage;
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
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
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
    private static final StateSnapshot PENDING = new StateSnapshot(SeckillStateStatus.PENDING, null);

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
    @Mock
    private SeckillAttemptClaimService attemptClaimService;
    @Mock
    private OrderNoGenerator orderNoGenerator;

    private SeckillOrderMessageHandler handler;

    @BeforeEach
    void setUp() {
        handler = new SeckillOrderMessageHandler(orderRepository, txService, luaExecutor, stateStore,
                new SeckillKeyBuilder(), lock, attemptClaimService, orderNoGenerator);
        lenient().when(lock.tryLock(anyString(), anyString())).thenReturn(true);
        lenient().when(orderNoGenerator.next()).thenReturn("S-1");
    }

    @Test
    void shouldDropProcessedAttempt() {
        when(stateStore.isProcessed(ACTIVITY_ID, SKU_ID, ATTEMPT)).thenReturn(true);

        handler.handle(MESSAGE);

        verify(stateStore, never()).get(ACTIVITY_ID, SKU_ID, USER_ID);
        verifyNoInteractions(txService, orderRepository, lock);
    }

    @Test
    void shouldDropMessageWhenStateMissing() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.empty());

        handler.handle(MESSAGE);

        verifyNoInteractions(txService, orderRepository, lock);
    }

    @Test
    void shouldDropMessageWhenStateTerminal() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(new StateSnapshot(SeckillStateStatus.SUCCESS, "S-1")));

        handler.handle(MESSAGE);

        verifyNoInteractions(txService, orderRepository, lock);
    }

    @Test
    void shouldDropMessageForAnotherAttempt() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(new StateSnapshot(SeckillStateStatus.PENDING, null, "att-2")));

        handler.handle(MESSAGE);

        verifyNoInteractions(txService, orderRepository, lock);
    }

    @Test
    void shouldDropWhenLockBusy() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.of(PENDING));
        when(lock.tryLock(anyString(), anyString())).thenReturn(false);

        handler.handle(MESSAGE);

        verifyNoInteractions(txService, orderRepository);
        verify(lock, never()).unlock(anyString(), anyString());
    }

    @Test
    void shouldRecheckStateUnderLock() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(PENDING))
                .thenReturn(Optional.of(new StateSnapshot(SeckillStateStatus.FAILED, null)));

        handler.handle(MESSAGE);

        verifyNoInteractions(txService, orderRepository);
        verify(lock).unlock(anyString(), anyString());
    }

    @Test
    void shouldMarkSuccessWhenActiveOrderAlreadyExists() {
        SeckillOrder order = order(0);
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.of(PENDING));
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(order));
        when(luaExecutor.markSuccess(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "S-1")).thenReturn(true);

        handler.handle(MESSAGE);

        verify(luaExecutor).markSuccess(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "S-1");
        verify(lock).unlock(anyString(), anyString());
        verifyNoInteractions(txService);
    }

    @Test
    void shouldSupersedeWhenActiveOrderBelongsToAnotherAttempt() {
        SeckillOrder order = order(0, "att-old");
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.of(PENDING));
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.of(order));
        when(luaExecutor.supersede(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "SUCCESS:S-1"))
                .thenReturn(true);

        handler.handle(MESSAGE);

        verify(luaExecutor).supersede(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "SUCCESS:S-1");
        verify(luaExecutor, never()).markSuccess(anyLong(), anyLong(), anyLong(), anyString(), anyString());
        verifyNoInteractions(txService);
    }

    @Test
    void shouldSupersedeWhenTransactionFailsButWinnerBelongsToAnotherAttempt() {
        SeckillOrder order = order(0, "att-old");
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.of(PENDING));
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(order));
        when(txService.create(MESSAGE, "S-1")).thenThrow(new RuntimeException("db error"));
        when(luaExecutor.supersede(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "SUCCESS:S-1"))
                .thenReturn(true);

        handler.handle(MESSAGE);

        verify(luaExecutor).supersede(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "SUCCESS:S-1");
        verify(luaExecutor, never()).markSuccess(anyLong(), anyLong(), anyLong(), anyString(), anyString());
        verify(attemptClaimService, never()).claimFailed(anyString(), anyLong(), anyLong(), anyLong());
    }

    @Test
    void shouldCreateOrderAndMarkSuccess() {
        SeckillOrder order = order(0);
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.of(PENDING));
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.empty());
        when(txService.create(MESSAGE, "S-1")).thenReturn(order);
        when(luaExecutor.markSuccess(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "S-1")).thenReturn(true);

        handler.handle(MESSAGE);

        verify(txService).create(MESSAGE, "S-1");
        verify(luaExecutor).markSuccess(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "S-1");
    }

    @Test
    void shouldSupersedeWhenTransactionReturnsOrderFromAnotherAttempt() {
        SeckillOrder order = order(0, "att-old");
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.of(PENDING));
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.empty());
        when(txService.create(MESSAGE, "S-1")).thenReturn(order);
        when(luaExecutor.supersede(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "SUCCESS:S-1"))
                .thenReturn(true);

        handler.handle(MESSAGE);

        verify(luaExecutor).supersede(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "SUCCESS:S-1");
        verify(luaExecutor, never()).markSuccess(anyLong(), anyLong(), anyLong(), anyString(), anyString());
    }

    @Test
    void shouldTreatDbFailureAsSuccessWhenActiveOrderExists() {
        SeckillOrder order = order(0);
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.of(PENDING));
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(order));
        when(txService.create(MESSAGE, "S-1")).thenThrow(new RuntimeException("stock conflict"));
        when(luaExecutor.markSuccess(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "S-1")).thenReturn(true);

        handler.handle(MESSAGE);

        verify(luaExecutor).markSuccess(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "S-1");
        verify(luaExecutor, never()).markFailed(anyLong(), anyLong(), anyLong(), anyString());
    }

    @Test
    void shouldClaimFailedWhenTransactionFailsWithoutOrder() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.of(PENDING));
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.empty());
        when(txService.create(MESSAGE, "S-1")).thenThrow(new RuntimeException("db error"));
        when(attemptClaimService.claimFailed(ATTEMPT, ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(claimed(SeckillAttemptClaimService.Status.FAILED, null));
        when(luaExecutor.markFailed(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT)).thenReturn(true);

        handler.handle(MESSAGE);

        verify(luaExecutor).markFailed(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT);
        verify(luaExecutor, never()).markSuccess(anyLong(), anyLong(), anyLong(), anyString(), anyString());
        // claim 必须在用户+SKU 锁内完成
        InOrder inOrder = inOrder(lock, attemptClaimService);
        inOrder.verify(lock).tryLock(anyString(), anyString());
        inOrder.verify(attemptClaimService).claimFailed(ATTEMPT, ACTIVITY_ID, SKU_ID, USER_ID);
        inOrder.verify(lock).unlock(anyString(), anyString());
    }

    @Test
    void shouldClaimFailedEvenForPermanentException() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.of(PENDING));
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.empty());
        when(txService.create(MESSAGE, "S-1")).thenThrow(new PermanentMessageException("SKU_NOT_FOUND"));
        when(attemptClaimService.claimFailed(ATTEMPT, ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(claimed(SeckillAttemptClaimService.Status.FAILED, null));
        when(luaExecutor.markFailed(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT)).thenReturn(true);

        handler.handle(MESSAGE);

        verify(luaExecutor).markFailed(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT);
    }

    @Test
    void shouldConvergeOrderedCancelledAfterClaim() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.of(PENDING));
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.empty());
        when(txService.create(MESSAGE, "S-1")).thenThrow(new RuntimeException("db error"));
        when(attemptClaimService.claimFailed(ATTEMPT, ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(claimed(SeckillAttemptClaimService.Status.ORDERED, "S-1"));
        when(orderRepository.findByOrderNo("S-1")).thenReturn(Optional.of(order(2)));
        when(luaExecutor.markCancelled(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "S-1"))
                .thenReturn(true);

        handler.handle(MESSAGE);

        verify(luaExecutor).markCancelled(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "S-1");
        verify(luaExecutor, never()).markSuccess(anyLong(), anyLong(), anyLong(), anyString(), anyString());
    }

    @Test
    void shouldConvergeOrderedRefundedAfterClaim() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.of(PENDING));
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.empty());
        when(txService.create(MESSAGE, "S-1")).thenThrow(new RuntimeException("db error"));
        when(attemptClaimService.claimFailed(ATTEMPT, ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(claimed(SeckillAttemptClaimService.Status.ORDERED, "S-1"));
        when(orderRepository.findByOrderNo("S-1")).thenReturn(Optional.of(order(3)));
        when(luaExecutor.markRefunded(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "S-1"))
                .thenReturn(true);

        handler.handle(MESSAGE);

        verify(luaExecutor).markRefunded(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT, "S-1");
    }

    @Test
    void shouldLeavePendingWhenClaimHitsDbError() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.of(PENDING));
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.empty());
        when(txService.create(MESSAGE, "S-1")).thenThrow(new RuntimeException("db error"));
        when(attemptClaimService.claimFailed(ATTEMPT, ACTIVITY_ID, SKU_ID, USER_ID))
                .thenThrow(new DataAccessResourceFailureException("db down"));

        handler.handle(MESSAGE);

        verify(luaExecutor, never()).markFailed(anyLong(), anyLong(), anyLong(), anyString());
        verify(luaExecutor, never()).markSuccess(anyLong(), anyLong(), anyLong(), anyString(), anyString());
        verify(lock).unlock(anyString(), anyString());
    }

    @Test
    void shouldLeavePendingWhenWinnerLookupFails() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.of(PENDING));
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.empty())
                .thenThrow(new DataAccessResourceFailureException("db down"));
        when(txService.create(MESSAGE, "S-1")).thenThrow(new RuntimeException("db error"));

        handler.handle(MESSAGE);

        verifyNoInteractions(attemptClaimService);
        verify(luaExecutor, never()).markFailed(anyLong(), anyLong(), anyLong(), anyString());
    }

    @Test
    void shouldLeavePendingWhenClaimOrderedButOrderMissing() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.of(PENDING));
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.empty());
        when(txService.create(MESSAGE, "S-1")).thenThrow(new RuntimeException("db error"));
        when(attemptClaimService.claimFailed(ATTEMPT, ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(claimed(SeckillAttemptClaimService.Status.ORDERED, "S-1"));
        when(orderRepository.findByOrderNo("S-1")).thenReturn(Optional.empty());

        handler.handle(MESSAGE);

        verify(luaExecutor, never()).markFailed(anyLong(), anyLong(), anyLong(), anyString());
        verify(luaExecutor, never()).markSuccess(anyLong(), anyLong(), anyLong(), anyString(), anyString());
    }

    @Test
    void shouldMarkFailedWhenClaimAlreadyFailed() {
        when(stateStore.get(ACTIVITY_ID, SKU_ID, USER_ID)).thenReturn(Optional.of(PENDING));
        when(orderRepository.findByActivitySkuUser(ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(Optional.empty());
        when(txService.create(MESSAGE, "S-1")).thenThrow(new RuntimeException("db error"));
        when(attemptClaimService.claimFailed(ATTEMPT, ACTIVITY_ID, SKU_ID, USER_ID))
                .thenReturn(claimed(SeckillAttemptClaimService.Status.ALREADY_FAILED, null));
        when(luaExecutor.markFailed(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT)).thenReturn(true);

        handler.handle(MESSAGE);

        verify(luaExecutor).markFailed(ACTIVITY_ID, SKU_ID, USER_ID, ATTEMPT);
    }

    private static SeckillAttemptClaimService.ClaimResult claimed(
            SeckillAttemptClaimService.Status status, String orderNo) {
        return new SeckillAttemptClaimService.ClaimResult(status, orderNo);
    }

    private static SeckillOrder order(int status) {
        return order(status, ATTEMPT);
    }

    private static SeckillOrder order(int status, String attemptId) {
        return new SeckillOrder(1L, "S-1", attemptId, ACTIVITY_ID, SKU_ID, USER_ID, 1,
                new BigDecimal("9.90"), new BigDecimal("9.90"), status, LocalDateTime.now().plusMinutes(15));
    }
}
