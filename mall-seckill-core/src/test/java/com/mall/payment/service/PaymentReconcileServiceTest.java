package com.mall.payment.service;

import com.mall.payment.entity.PaymentAnomaly;
import com.mall.payment.repository.PayOrderRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PaymentReconcileServiceTest {

    @Mock
    private PayOrderRepository payOrderRepository;

    @Test
    void shouldReportPaidPaymentWithoutPaidOrder() {
        when(payOrderRepository.findPaidAnomalies(200)).thenReturn(List.of(
                new PaymentAnomaly("P-1", 1, "N-1", new BigDecimal("10.00"), "MOCK-P-1", 2)));

        int anomalies = new PaymentReconcileService(payOrderRepository).reconcile(200);

        assertThat(anomalies).isEqualTo(1);
    }

    @Test
    void shouldReturnZeroWhenNoAnomaly() {
        when(payOrderRepository.findPaidAnomalies(200)).thenReturn(List.of());

        assertThat(new PaymentReconcileService(payOrderRepository).reconcile(200)).isZero();
    }
}
