package com.mall.trade.controller;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.payment.api.dto.PayableOrder;
import com.mall.trade.api.dto.SeckillRefundStockRequest;
import com.mall.trade.service.NormalOrderPaymentService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InternalCommerceOrderControllerTest {

    @Mock
    private NormalOrderPaymentService normalOrderPaymentService;

    private InternalCommerceOrderController controller() {
        return new InternalCommerceOrderController(normalOrderPaymentService);
    }

    @Test
    void shouldDelegateFindPaidAndRefund() {
        PayableOrder order = new PayableOrder(1, "N-1", 7L, new BigDecimal("10.00"), 0,
                LocalDateTime.now().plusMinutes(15));
        when(normalOrderPaymentService.find("N-1")).thenReturn(Optional.of(order));
        when(normalOrderPaymentService.markPaid("N-1")).thenReturn(true);
        when(normalOrderPaymentService.refundAndRestore("N-1")).thenReturn(true);

        assertThat(controller().findOrder("N-1").data()).isEqualTo(order);
        assertThat(controller().markPaid("N-1").data()).isTrue();
        assertThat(controller().refund("N-1").data()).isTrue();
    }

    @Test
    void shouldReturnNotFoundWhenOrderMissing() {
        when(normalOrderPaymentService.find("N-404")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> controller().findOrder("N-404"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ORDER_NOT_FOUND));
    }

    @Test
    void shouldDelegateSeckillRefundStockRestore() {
        controller().restoreSeckillRefundStock(new SeckillRefundStockRequest("S-1", 1001L, 1));

        verify(normalOrderPaymentService).restoreSeckillRefundStock("S-1", 1001L, 1);
    }
}
