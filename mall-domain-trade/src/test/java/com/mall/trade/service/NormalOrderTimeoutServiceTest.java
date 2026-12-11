package com.mall.trade.service;

import com.mall.trade.entity.NormalOrder;
import com.mall.trade.repository.NormalOrderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NormalOrderTimeoutServiceTest {

    private static final NormalOrder ORDER = new NormalOrder(1L, "N-1", "req-1", 1L, 1,
            new BigDecimal("19.90"), new BigDecimal("19.90"), 0, LocalDateTime.now().minusMinutes(1));

    @Mock
    private NormalOrderRepository orderRepository;
    @Mock
    private NormalOrderCancelTxService cancelTxService;

    private NormalOrderTimeoutService service;

    @BeforeEach
    void setUp() {
        service = new NormalOrderTimeoutService(orderRepository, cancelTxService);
    }

    @Test
    void shouldCancelExpiredOrder() {
        when(orderRepository.findExpired(any(LocalDateTime.class), eq(200))).thenReturn(List.of(ORDER));
        when(cancelTxService.cancel(ORDER)).thenReturn(true);

        int cancelled = service.cancelExpired(200);

        assertThat(cancelled).isEqualTo(1);
    }

    @Test
    void shouldSkipWhenCasFailed() {
        when(orderRepository.findExpired(any(LocalDateTime.class), eq(200))).thenReturn(List.of(ORDER));
        when(cancelTxService.cancel(ORDER)).thenReturn(false);

        int cancelled = service.cancelExpired(200);

        assertThat(cancelled).isZero();
    }
}
