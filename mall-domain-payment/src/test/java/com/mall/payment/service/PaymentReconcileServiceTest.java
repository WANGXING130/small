package com.mall.payment.service;

import com.mall.payment.api.dto.PayableOrder;
import com.mall.payment.entity.PayOrder;
import com.mall.payment.entity.PaymentReconcileResult;
import com.mall.payment.repository.PayOrderRepository;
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
class PaymentReconcileServiceTest {

    private static final long BIZ_TYPE = 1L;
    private static final String ORDER_NO = "N-1";
    private static final String PAY_NO = "P-1";

    @Mock
    private PayOrderRepository payOrderRepository;
    @Mock
    private PaymentOrderGateway orderGateway;

    private PaymentReconcileService service;

    @BeforeEach
    void setUp() {
        service = new PaymentReconcileService(payOrderRepository, orderGateway);
    }

    @Test
    void shouldAutoFixPendingOrder() {
        when(payOrderRepository.findPaidAfter(0, 200)).thenReturn(List.of(pay(1)));
        when(orderGateway.find((int) BIZ_TYPE, ORDER_NO)).thenReturn(Optional.of(order(0, future())));
        when(orderGateway.markPaid((int) BIZ_TYPE, ORDER_NO)).thenReturn(true);

        PaymentReconcileResult result = service.reconcile(200);

        assertThat(result.anomalies()).isEqualTo(1);
        assertThat(result.fixed()).isEqualTo(1);
        assertThat(result.needsRefund()).isZero();
        verify(orderGateway).markPaid((int) BIZ_TYPE, ORDER_NO);
    }

    @Test
    void shouldIgnoreConsistentPaidOrder() {
        when(payOrderRepository.findPaidAfter(0, 200)).thenReturn(List.of(pay(1)));
        when(orderGateway.find((int) BIZ_TYPE, ORDER_NO)).thenReturn(Optional.of(order(1, future())));

        PaymentReconcileResult result = service.reconcile(200);

        assertThat(result.anomalies()).isZero();
        assertThat(result.fixed()).isZero();
        assertThat(result.needsRefund()).isZero();
        verify(orderGateway, never()).markPaid((int) BIZ_TYPE, ORDER_NO);
    }

    @Test
    void shouldReportClosedOrderWithoutTouchingIt() {
        when(payOrderRepository.findPaidAfter(0, 200)).thenReturn(List.of(pay(1)));
        when(orderGateway.find((int) BIZ_TYPE, ORDER_NO)).thenReturn(Optional.of(order(2, future())));

        PaymentReconcileResult result = service.reconcile(200);

        assertThat(result.anomalies()).isEqualTo(1);
        assertThat(result.fixed()).isZero();
        assertThat(result.needsRefund()).isEqualTo(1);
        verify(orderGateway, never()).markPaid((int) BIZ_TYPE, ORDER_NO);
    }

    @Test
    void shouldReportWhenAutoFixFails() {
        when(payOrderRepository.findPaidAfter(0, 200)).thenReturn(List.of(pay(1)));
        when(orderGateway.find((int) BIZ_TYPE, ORDER_NO)).thenReturn(Optional.of(order(0, future())));
        when(orderGateway.markPaid((int) BIZ_TYPE, ORDER_NO)).thenReturn(false);

        PaymentReconcileResult result = service.reconcile(200);

        assertThat(result.anomalies()).isEqualTo(1);
        assertThat(result.fixed()).isZero();
        assertThat(result.needsRefund()).isEqualTo(1);
    }

    @Test
    void shouldCloseStalePendingWhenOrderMissing() {
        when(payOrderRepository.findPendingAfter(0, 200)).thenReturn(List.of(pay(0)));
        when(orderGateway.find((int) BIZ_TYPE, ORDER_NO)).thenReturn(Optional.empty());
        when(payOrderRepository.markClosed(PAY_NO)).thenReturn(1);

        assertThat(service.closeStalePending(200)).isEqualTo(1);
    }

    @Test
    void shouldCloseStalePendingWhenOrderCancelled() {
        when(payOrderRepository.findPendingAfter(0, 200)).thenReturn(List.of(pay(0)));
        when(orderGateway.find((int) BIZ_TYPE, ORDER_NO)).thenReturn(Optional.of(order(2, future())));
        when(payOrderRepository.markClosed(PAY_NO)).thenReturn(1);

        assertThat(service.closeStalePending(200)).isEqualTo(1);
    }

    @Test
    void shouldCloseStalePendingWhenOrderExpired() {
        when(payOrderRepository.findPendingAfter(0, 200)).thenReturn(List.of(pay(0)));
        when(orderGateway.find((int) BIZ_TYPE, ORDER_NO)).thenReturn(Optional.of(order(0, past())));
        when(payOrderRepository.markClosed(PAY_NO)).thenReturn(1);

        assertThat(service.closeStalePending(200)).isEqualTo(1);
    }

    @Test
    void shouldKeepPendingWhenOrderStillActive() {
        when(payOrderRepository.findPendingAfter(0, 200)).thenReturn(List.of(pay(0)));
        when(orderGateway.find((int) BIZ_TYPE, ORDER_NO)).thenReturn(Optional.of(order(0, future())));

        assertThat(service.closeStalePending(200)).isZero();
        verify(payOrderRepository, never()).markClosed(PAY_NO);
    }

    @Test
    void shouldReturnZeroWhenNoRows() {
        when(payOrderRepository.findPaidAfter(0, 200)).thenReturn(List.of());
        when(payOrderRepository.findPendingAfter(0, 200)).thenReturn(List.of());

        PaymentReconcileResult result = service.reconcile(200);

        assertThat(result.anomalies()).isZero();
        assertThat(service.closeStalePending(200)).isZero();
    }

    private static PayOrder pay(int status) {
        return new PayOrder(1L, PAY_NO, (int) BIZ_TYPE, ORDER_NO, 1L,
                new BigDecimal("10.00"), status, null, LocalDateTime.now());
    }

    private static PayableOrder order(int status, LocalDateTime expireTime) {
        return new PayableOrder((int) BIZ_TYPE, ORDER_NO, 1L, new BigDecimal("10.00"),
                status, expireTime);
    }

    private static LocalDateTime future() {
        return LocalDateTime.now().plusMinutes(15);
    }

    private static LocalDateTime past() {
        return LocalDateTime.now().minusMinutes(1);
    }
}
