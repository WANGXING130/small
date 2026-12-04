package com.mall.close.service;

import com.mall.trade.entity.NormalOrder;
import com.mall.trade.repository.NormalOrderRepository;
import com.mall.trade.service.NormalOrderCancelTxService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NormalOrderCloseServiceTest {

    private static final String ORDER_NO = "N-1";

    @Mock
    private NormalOrderRepository orderRepository;
    @Mock
    private NormalOrderCancelTxService cancelTxService;

    private NormalOrderCloseService service;

    @BeforeEach
    void setUp() {
        service = new NormalOrderCloseService(orderRepository, cancelTxService);
    }

    @Test
    void shouldSkipMissingOrder() {
        when(orderRepository.findByOrderNo(ORDER_NO)).thenReturn(Optional.empty());

        assertThat(service.close(ORDER_NO).status()).isEqualTo(CloseResult.Status.SKIPPED);
    }

    @Test
    void shouldSkipPaidOrder() {
        when(orderRepository.findByOrderNo(ORDER_NO))
                .thenReturn(Optional.of(order(1, LocalDateTime.now().minusMinutes(1))));

        assertThat(service.close(ORDER_NO).status()).isEqualTo(CloseResult.Status.SKIPPED);
    }

    @Test
    void shouldReturnNotDueWhenNotExpired() {
        when(orderRepository.findByOrderNo(ORDER_NO))
                .thenReturn(Optional.of(order(0, LocalDateTime.now().plusMinutes(5))));

        CloseResult result = service.close(ORDER_NO);

        assertThat(result.status()).isEqualTo(CloseResult.Status.NOT_DUE);
        assertThat(result.remainingSeconds()).isPositive();
    }

    @Test
    void shouldCloseExpiredOrder() {
        NormalOrder order = order(0, LocalDateTime.now().minusMinutes(1));
        when(orderRepository.findByOrderNo(ORDER_NO)).thenReturn(Optional.of(order));
        when(cancelTxService.cancel(order)).thenReturn(true);

        assertThat(service.close(ORDER_NO).status()).isEqualTo(CloseResult.Status.CLOSED);
        verify(cancelTxService).cancel(order);
    }

    private static NormalOrder order(int status, LocalDateTime expireTime) {
        return new NormalOrder(1L, ORDER_NO, "req-1", 1L, 1,
                new BigDecimal("10.00"), new BigDecimal("10.00"), status, expireTime);
    }
}
