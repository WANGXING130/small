package com.mall.payment.service;

import com.mall.payment.api.dto.PayableOrder;
import com.mall.payment.api.port.PayableOrderPort;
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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PaymentOrderGatewayTest {

    private static final String ORDER_NO = "N-1";

    @Mock
    private PayableOrderPort normalPort;
    @Mock
    private PayableOrderPort seckillPort;

    private PaymentOrderGateway gateway;

    @BeforeEach
    void setUp() {
        when(normalPort.bizType()).thenReturn(PayableOrderPort.BIZ_NORMAL);
        when(seckillPort.bizType()).thenReturn(PayableOrderPort.BIZ_SECKILL);
        gateway = new PaymentOrderGateway(List.of(normalPort, seckillPort));
    }

    @Test
    void shouldFindNormalOrderFirst() {
        PayableOrder order = payable(PayableOrderPort.BIZ_NORMAL);
        when(normalPort.find(ORDER_NO)).thenReturn(Optional.of(order));

        assertThat(gateway.find(ORDER_NO)).contains(order);
        verify(seckillPort, never()).find(ORDER_NO);
    }

    @Test
    void shouldRouteSeckillOrderByPrefixWithoutCallingNormalPort() {
        String orderNo = "S-1";
        PayableOrder order = payable(PayableOrderPort.BIZ_SECKILL);
        when(seckillPort.find(orderNo)).thenReturn(Optional.of(order));

        assertThat(gateway.find(orderNo)).contains(order);
        verify(normalPort, never()).find(orderNo);
    }

    @Test
    void shouldRouteByPrefixEvenWhenPortOrderReversed() {
        PaymentOrderGateway reversed = new PaymentOrderGateway(List.of(seckillPort, normalPort));
        PayableOrder normalOrder = payable(PayableOrderPort.BIZ_NORMAL);
        when(normalPort.find("N-2")).thenReturn(Optional.of(normalOrder));

        assertThat(reversed.find("N-2")).contains(normalOrder);
        verify(seckillPort, never()).find("N-2");
    }

    @Test
    void shouldReturnEmptyWhenNoPortFindsUnknownPrefixOrder() {
        when(normalPort.find("X-1")).thenReturn(Optional.empty());
        when(seckillPort.find("X-1")).thenReturn(Optional.empty());

        assertThat(gateway.find("X-1")).isEmpty();
    }

    @Test
    void shouldDispatchMarkPaidByBizType() {
        when(normalPort.markPaid(ORDER_NO)).thenReturn(true);
        when(seckillPort.markPaid(ORDER_NO)).thenReturn(false);

        assertThat(gateway.markPaid(PayableOrderPort.BIZ_NORMAL, ORDER_NO)).isTrue();
        assertThat(gateway.markPaid(PayableOrderPort.BIZ_SECKILL, ORDER_NO)).isFalse();
    }

    @Test
    void shouldDispatchMarkRefundedByBizType() {
        when(seckillPort.markRefunded(ORDER_NO)).thenReturn(true);

        assertThat(gateway.markRefunded(PayableOrderPort.BIZ_SECKILL, ORDER_NO)).isTrue();
        verify(normalPort, never()).markRefunded(ORDER_NO);
    }

    @Test
    void shouldReturnFalseForUnknownBizType() {
        assertThat(gateway.markPaid(99, ORDER_NO)).isFalse();
        verify(normalPort, never()).markPaid(ORDER_NO);
        verify(seckillPort, never()).markPaid(ORDER_NO);
    }

    private static PayableOrder payable(int bizType) {
        return new PayableOrder(bizType, ORDER_NO, 1L, new BigDecimal("10.00"), 0,
                LocalDateTime.now().plusMinutes(15));
    }
}
