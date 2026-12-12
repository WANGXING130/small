package com.mall.seckill.core.service.close;

import com.mall.close.api.CloseResult;
import com.mall.seckill.core.entity.ExpiredOrder;
import com.mall.seckill.core.entity.SeckillOrder;
import com.mall.seckill.core.redis.RedisDistributedLock;
import com.mall.seckill.core.redis.SeckillKeyBuilder;
import com.mall.seckill.core.redis.SeckillLuaExecutor;
import com.mall.seckill.core.repository.SeckillOrderRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SeckillCancelServiceTest {

    private static final ExpiredOrder ORDER =
            new ExpiredOrder("S-1", "att-1", 1001L, 2001L, 9L);

    @Mock
    private SeckillOrderRepository orderRepository;
    @Mock
    private SeckillCancelTxService cancelTxService;
    @Mock
    private SeckillLuaExecutor luaExecutor;
    @Mock
    private RedisDistributedLock lock;

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private SeckillCancelService service;

    @BeforeEach
    void setUp() {
        service = new SeckillCancelService(orderRepository, cancelTxService, luaExecutor,
                new SeckillKeyBuilder(), lock, registry);
        lenient().when(lock.tryLock(anyString(), anyString())).thenReturn(true);
    }

    @Test
    void shouldCancelAndTransitionState() {
        when(orderRepository.findExpired(any(LocalDateTime.class), eq(200))).thenReturn(List.of(ORDER));
        when(cancelTxService.cancel(ORDER)).thenReturn(true);
        when(luaExecutor.markCancelled(1001L, 2001L, 9L, "att-1", "S-1")).thenReturn(true);

        int cancelled = service.cancelExpired(200);

        assertThat(cancelled).isEqualTo(1);
        verify(luaExecutor).markCancelled(1001L, 2001L, 9L, "att-1", "S-1");
        verify(lock).unlock(anyString(), anyString());
    }

    @Test
    void shouldSkipWhenCasFailed() {
        when(orderRepository.findExpired(any(LocalDateTime.class), eq(200))).thenReturn(List.of(ORDER));
        when(cancelTxService.cancel(ORDER)).thenReturn(false);

        int cancelled = service.cancelExpired(200);

        assertThat(cancelled).isZero();
        verifyNoInteractions(luaExecutor);
    }

    @Test
    void shouldCancelSingleExpiredOrder() {
        SeckillOrder order = new SeckillOrder(1L, "S-1", "att-1", 1001L, 2001L, 9L, 1,
                new BigDecimal("10.00"), new BigDecimal("10.00"), 0,
                LocalDateTime.now().minusSeconds(1));
        when(orderRepository.findByOrderNo("S-1")).thenReturn(Optional.of(order));
        when(cancelTxService.cancel(ORDER)).thenReturn(true);
        when(luaExecutor.markCancelled(1001L, 2001L, 9L, "att-1", "S-1")).thenReturn(true);

        CloseResult result = service.cancelOne("S-1");

        assertThat(result.status()).isEqualTo(CloseResult.Status.CLOSED);
        verify(luaExecutor).markCancelled(1001L, 2001L, 9L, "att-1", "S-1");
    }

    @Test
    void shouldSkipWhenLockBusy() {
        when(orderRepository.findExpired(any(LocalDateTime.class), eq(200))).thenReturn(List.of(ORDER));
        when(lock.tryLock(anyString(), anyString())).thenReturn(false);

        int cancelled = service.cancelExpired(200);

        assertThat(cancelled).isZero();
        verifyNoInteractions(cancelTxService, luaExecutor);
    }

    @Test
    void shouldStillCloseWhenRedisStateWriteFails() {
        when(orderRepository.findByOrderNo("S-1")).thenReturn(Optional.of(
                new SeckillOrder(1L, "S-1", "att-1", 1001L, 2001L, 9L, 1,
                        new BigDecimal("10.00"), new BigDecimal("10.00"), 0,
                        LocalDateTime.now().minusSeconds(1))));
        when(cancelTxService.cancel(ORDER)).thenReturn(true);
        when(luaExecutor.markCancelled(1001L, 2001L, 9L, "att-1", "S-1"))
                .thenThrow(new RuntimeException("redis down"));

        CloseResult result = service.cancelOne("S-1");

        assertThat(result.status()).isEqualTo(CloseResult.Status.CLOSED);
        assertThat(registry.counter("seckill_cancel_state_write_error_total").count())
                .isEqualTo(1.0);
    }
}
