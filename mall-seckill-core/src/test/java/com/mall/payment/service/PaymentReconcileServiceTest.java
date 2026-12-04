package com.mall.payment.service;

import com.mall.payment.entity.PaymentAnomaly;
import com.mall.payment.entity.PaymentReconcileResult;
import com.mall.payment.repository.PayOrderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PaymentReconcileServiceTest {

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
        when(payOrderRepository.findPaidAnomalies(200)).thenReturn(List.of(anomaly(0)));
        when(orderGateway.markPaid(1, "N-1")).thenReturn(true);

        PaymentReconcileResult result = service.reconcile(200);

        assertThat(result.anomalies()).isEqualTo(1);
        assertThat(result.fixed()).isEqualTo(1);
        assertThat(result.needsRefund()).isZero();
        verify(orderGateway).markPaid(1, "N-1");
    }

    @Test
    void shouldReportClosedOrderWithoutTouchingIt() {
        when(payOrderRepository.findPaidAnomalies(200)).thenReturn(List.of(anomaly(2)));

        PaymentReconcileResult result = service.reconcile(200);

        assertThat(result.fixed()).isZero();
        assertThat(result.needsRefund()).isEqualTo(1);
        verify(orderGateway, never()).markPaid(1, "N-1");
    }

    @Test
    void shouldReportWhenAutoFixFails() {
        when(payOrderRepository.findPaidAnomalies(200)).thenReturn(List.of(anomaly(0)));
        when(orderGateway.markPaid(1, "N-1")).thenReturn(false);

        PaymentReconcileResult result = service.reconcile(200);

        assertThat(result.fixed()).isZero();
        assertThat(result.needsRefund()).isEqualTo(1);
    }

    @Test
    void shouldCloseStalePendingPayments() {
        when(payOrderRepository.closeStalePending(200)).thenReturn(3);

        assertThat(service.closeStalePending(200)).isEqualTo(3);
        verify(payOrderRepository).closeStalePending(200);
    }

    @Test
    void shouldReturnZeroWhenNoAnomaly() {
        when(payOrderRepository.findPaidAnomalies(200)).thenReturn(List.of());

        PaymentReconcileResult result = service.reconcile(200);

        assertThat(result.anomalies()).isZero();
        assertThat(result.fixed()).isZero();
        assertThat(result.needsRefund()).isZero();
    }

    private static PaymentAnomaly anomaly(int orderStatus) {
        return new PaymentAnomaly("P-1", 1, "N-1", new BigDecimal("10.00"), orderStatus);
    }
}
