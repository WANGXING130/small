package com.mall.payment.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall.infra.properties.PaymentProperties;
import com.mall.payment.entity.PaymentOutboxEvent;
import com.mall.payment.repository.PaymentOutboxEventRepository;
import com.mall.seckill.api.dto.SeckillOrderLine;
import com.mall.seckill.api.port.SeckillOrderQueryPort;
import com.mall.seckill.api.port.SeckillRefundStatePort;
import com.mall.trade.api.port.RefundStockPort;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PaymentOutboxRelayServiceTest {

    @Mock
    private PaymentOutboxEventRepository outboxRepository;
    @Mock
    private RefundStockPort refundStockPort;
    @Mock
    private SeckillOrderQueryPort seckillOrderQueryPort;
    @Mock
    private SeckillRefundStatePort seckillRefundStatePort;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final PaymentProperties properties = new PaymentProperties();
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    private PaymentOutboxRelayService service() {
        return new PaymentOutboxRelayService(outboxRepository, objectMapper, refundStockPort,
                seckillOrderQueryPort, seckillRefundStatePort, properties, registry);
    }

    private void stubPendingAndClaim(long id, PaymentOutboxEvent event) {
        when(outboxRepository.findPending(any(LocalDateTime.class), any(LocalDateTime.class),
                eq(10))).thenReturn(List.of(event));
        when(outboxRepository.claim(eq(id), anyString(), any(LocalDateTime.class),
                any(LocalDateTime.class))).thenReturn(1);
    }

    @Test
    void shouldRestoreSeckillStockAndScheduleRefundState() throws Exception {
        PaymentOutboxEvent event = event(1L, "e-1",
                new PaymentRefundCompensationEvent("R-1", "P-1",
                        PaymentOrderGateway.BIZ_SECKILL, "S-1"));
        stubPendingAndClaim(1L, event);
        when(seckillOrderQueryPort.findLine("S-1"))
                .thenReturn(Optional.of(new SeckillOrderLine(2001L, 1)));

        int sent = service().relay(10);

        assertThat(sent).isEqualTo(1);
        verify(refundStockPort).restoreSeckillLine("S-1", 2001L, 1);
        verify(seckillRefundStatePort).schedule("R-1", "S-1");
        verify(outboxRepository).markSent(1L);
        verify(refundStockPort, never()).restore(anyInt(), anyString());
    }

    @Test
    void shouldRestoreNormalStockAndRefreshGauges() throws Exception {
        PaymentOutboxEvent event = event(2L, "e-2",
                new PaymentRefundCompensationEvent("R-2", "P-2",
                        PaymentOrderGateway.BIZ_NORMAL, "N-2"));
        stubPendingAndClaim(2L, event);
        when(outboxRepository.countByStatus(0)).thenReturn(3);
        when(outboxRepository.countByStatus(2)).thenReturn(1);

        PaymentOutboxRelayService service = service();
        assertThat(service.relay(10)).isEqualTo(1);

        verify(refundStockPort).restore(PaymentOrderGateway.BIZ_NORMAL, "N-2");
        verify(outboxRepository).markSent(2L);
        verifyNoInteractions(seckillOrderQueryPort, seckillRefundStatePort);
        assertThat(registry.get("payment_outbox_pending").gauge().value()).isEqualTo(3.0);
        assertThat(registry.get("payment_outbox_dead").gauge().value()).isEqualTo(1.0);
        assertThat(registry.get("payment_outbox_relay_last_run_timestamp_seconds")
                .gauge().value()).isGreaterThan(0.0);
    }

    @Test
    void shouldUpdateHeartbeatEvenWhenPendingQueryFails() {
        when(outboxRepository.findPending(any(LocalDateTime.class), any(LocalDateTime.class),
                eq(10))).thenThrow(new IllegalStateException("db down"));
        PaymentOutboxRelayService service = service();

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.relay(10))
                .isInstanceOf(IllegalStateException.class);

        assertThat(registry.get("payment_outbox_relay_last_run_timestamp_seconds")
                .gauge().value()).isGreaterThan(0.0);
    }

    @Test
    void shouldStillScheduleRefundStateWhenSeckillLineMissing() throws Exception {
        PaymentOutboxEvent event = event(3L, "e-3",
                new PaymentRefundCompensationEvent("R-3", "P-3",
                        PaymentOrderGateway.BIZ_SECKILL, "S-3"));
        stubPendingAndClaim(3L, event);
        when(seckillOrderQueryPort.findLine("S-3")).thenReturn(Optional.empty());

        assertThat(service().relay(10)).isEqualTo(1);

        verify(refundStockPort, never()).restoreSeckillLine(anyString(), anyLong(), anyInt());
        verify(seckillRefundStatePort).schedule("R-3", "S-3");
        verify(outboxRepository).markSent(3L);
    }

    @Test
    void shouldRetryAndMarkDeadWhenCompensationFails() throws Exception {
        properties.setOutboxMaxAttempts(2);
        properties.setOutboxBackoffSeconds(30);
        PaymentOutboxEvent event = event(4L, "e-4",
                new PaymentRefundCompensationEvent("R-4", "P-4",
                        PaymentOrderGateway.BIZ_SECKILL, "S-4"));
        event = new PaymentOutboxEvent(event.id(), event.eventId(), event.eventType(),
                event.payload(), 0, 1, event.nextRetryAt(), null,
                event.createdAt(), null, null, null);
        stubPendingAndClaim(4L, event);
        when(seckillOrderQueryPort.findLine("S-4"))
                .thenThrow(new IllegalStateException("remote down"));

        assertThat(service().relay(10)).isZero();

        verify(outboxRepository).markRetry(eq(4L), any(LocalDateTime.class),
                eq("remote down"), eq(2));
        verify(outboxRepository, never()).markSent(anyLong());
        verifyNoInteractions(refundStockPort, seckillRefundStatePort);
    }

    @Test
    void shouldSkipEventWhenClaimLost() throws Exception {
        PaymentOutboxEvent event = event(5L, "e-5",
                new PaymentRefundCompensationEvent("R-5", "P-5",
                        PaymentOrderGateway.BIZ_NORMAL, "N-5"));
        when(outboxRepository.findPending(any(LocalDateTime.class), any(LocalDateTime.class),
                eq(10))).thenReturn(List.of(event));
        when(outboxRepository.claim(eq(5L), anyString(), any(LocalDateTime.class),
                any(LocalDateTime.class))).thenReturn(0);

        assertThat(service().relay(10)).isZero();

        verify(outboxRepository, never()).markSent(anyLong());
        verifyNoInteractions(refundStockPort, seckillOrderQueryPort, seckillRefundStatePort);
    }

    private PaymentOutboxEvent event(long id, String eventId,
                                     PaymentRefundCompensationEvent payload) throws Exception {
        return new PaymentOutboxEvent(id, eventId, "REFUND_COMPENSATION",
                objectMapper.writeValueAsString(payload), 0, 0,
                LocalDateTime.now(), null, LocalDateTime.now(), null, null, null);
    }
}
