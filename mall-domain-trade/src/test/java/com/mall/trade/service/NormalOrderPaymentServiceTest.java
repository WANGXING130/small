package com.mall.trade.service;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.payment.api.dto.PayableOrder;
import com.mall.trade.entity.NormalOrder;
import com.mall.trade.repository.NormalOrderRepository;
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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NormalOrderPaymentServiceTest {

    private static final String ORDER_NO = "N-1";

    @Mock
    private NormalOrderRepository normalOrderRepository;
    @Mock
    private RefundStockService refundStockService;

    private NormalOrderPaymentService service;

    @BeforeEach
    void setUp() {
        service = new NormalOrderPaymentService(normalOrderRepository, refundStockService);
    }

    @Test
    void shouldFindPayableOrderView() {
        LocalDateTime expire = LocalDateTime.now().plusMinutes(15);
        when(normalOrderRepository.findByOrderNo(ORDER_NO))
                .thenReturn(Optional.of(order(0, expire)));

        Optional<PayableOrder> found = service.find(ORDER_NO);

        assertThat(found).isPresent();
        assertThat(found.get().bizType()).isEqualTo(1);
        assertThat(found.get().orderNo()).isEqualTo(ORDER_NO);
        assertThat(found.get().userId()).isEqualTo(7L);
        assertThat(found.get().amount()).isEqualByComparingTo(new BigDecimal("10.00"));
        assertThat(found.get().expireTime()).isEqualTo(expire);
    }

    @Test
    void shouldMarkPaidByCas() {
        when(normalOrderRepository.markPaidByPayment(ORDER_NO)).thenReturn(1);

        assertThat(service.markPaid(ORDER_NO)).isTrue();
    }

    @Test
    void shouldRefundOrderAndRestoreStockInOneCall() {
        when(normalOrderRepository.findByOrderNo(ORDER_NO)).thenReturn(Optional.of(order(1, null)));
        when(normalOrderRepository.markRefundedByPayment(ORDER_NO)).thenReturn(1);

        assertThat(service.refundAndRestore(ORDER_NO)).isTrue();

        verify(refundStockService).restore(RefundStockService.BIZ_NORMAL, ORDER_NO);
    }

    @Test
    void shouldBeIdempotentWhenOrderAlreadyRefunded() {
        when(normalOrderRepository.findByOrderNo(ORDER_NO)).thenReturn(Optional.of(order(3, null)));

        assertThat(service.refundAndRestore(ORDER_NO)).isTrue();

        verify(normalOrderRepository, never()).markRefundedByPayment(ORDER_NO);
        verify(refundStockService).restore(RefundStockService.BIZ_NORMAL, ORDER_NO);
    }

    @Test
    void shouldReturnFalseWhenOrderNotPaid() {
        when(normalOrderRepository.findByOrderNo(ORDER_NO)).thenReturn(Optional.of(order(0, null)));

        assertThat(service.refundAndRestore(ORDER_NO)).isFalse();

        verify(normalOrderRepository, never()).markRefundedByPayment(ORDER_NO);
        verify(refundStockService, never()).restore(RefundStockService.BIZ_NORMAL, ORDER_NO);
    }

    @Test
    void shouldRejectRefundWhenOrderMissingAndSkipMarkRefundedIfCasLoses() {
        when(normalOrderRepository.findByOrderNo("N-404")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.refundAndRestore("N-404"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ORDER_NOT_FOUND));

        when(normalOrderRepository.findByOrderNo(ORDER_NO)).thenReturn(Optional.of(order(1, null)));
        when(normalOrderRepository.markRefundedByPayment(ORDER_NO)).thenReturn(0);
        assertThat(service.refundAndRestore(ORDER_NO)).isFalse();
        verify(refundStockService, never()).restore(RefundStockService.BIZ_NORMAL, ORDER_NO);
    }

    @Test
    void shouldDelegateSeckillRefundStockRestore() {
        service.restoreSeckillRefundStock("S-1", 1001L, 1);

        verify(refundStockService).restoreSeckillLine("S-1", 1001L, 1);
    }

    private static NormalOrder order(int status, LocalDateTime expireTime) {
        return new NormalOrder(1L, ORDER_NO, "req-1", 7L, 1, new BigDecimal("10.00"),
                new BigDecimal("10.00"), status, expireTime);
    }
}
