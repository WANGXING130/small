package com.mall.payment.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall.infra.properties.PaymentProperties;
import com.mall.payment.entity.PaymentOutboxEvent;
import com.mall.payment.repository.PaymentOutboxEventRepository;
import com.mall.seckill.api.dto.SeckillOrderLine;
import com.mall.seckill.api.port.SeckillOrderQueryPort;
import com.mall.seckill.api.port.SeckillRefundStatePort;
import com.mall.trade.api.port.RefundStockPort;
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

    private PaymentOutboxRelayService service() {
        return new PaymentOutboxRelayService(outboxRepository, objectMapper, refundStockPort,
                seckillOrderQueryPort, seckillRefundStatePort, properties);
    }

    @Test
    void shouldRestoreSeckillStockAndScheduleRefundState() throws Exception {
        PaymentOutboxEvent event = event(1L, "e-1",
                new PaymentRefundCompensationEvent("R-1", "P-1",
                        PaymentOrderGateway.BIZ_SECKILL, "S-1"));
        when(outboxRepository.findPending(any(LocalDateTime.class), eq(10)))
                .thenReturn(List.of(event));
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
    void shouldRestoreNormalStockWithoutSeckillCalls() throws Exception {
        PaymentOutboxEvent event = event(2L, "e-2",
                new PaymentRefundCompensationEvent("R-2", "P-2",
                        PaymentOrderGateway.BIZ_NORMAL, "N-2"));
        when(outboxRepository.findPending(any(LocalDateTime.class), eq(10)))
                .thenReturn(List.of(event));

        assertThat(service().relay(10)).isEqualTo(1);

        verify(refundStockPort).restore(PaymentOrderGateway.BIZ_NORMAL, "N-2");
        verify(outboxRepository).markSent(2L);
        verifyNoInteractions(seckillOrderQueryPort, seckillRefundStatePort);
    }

    @Test
    void shouldStillScheduleRefundStateWhenSeckillLineMissing() throws Exception {
        PaymentOutboxEvent event = event(3L, "e-3",
                new PaymentRefundCompensationEvent("R-3", "P-3",
                        PaymentOrderGateway.BIZ_SECKILL, "S-3"));
        when(outboxRepository.findPending(any(LocalDateTime.class), eq(10)))
                .thenReturn(List.of(event));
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
                event.createdAt(), null);
        when(outboxRepository.findPending(any(LocalDateTime.class), eq(10)))
                .thenReturn(List.of(event));
        when(seckillOrderQueryPort.findLine("S-4"))
                .thenThrow(new IllegalStateException("remote down"));

        assertThat(service().relay(10)).isZero();

        verify(outboxRepository).markRetry(eq(4L), any(LocalDateTime.class),
                eq("remote down"), eq(2));
        verify(outboxRepository, never()).markSent(anyLong());
        verifyNoInteractions(refundStockPort, seckillRefundStatePort);
    }

    @Test
    void shouldProcessEventByIdAndIgnoreNonPending() throws Exception {
        PaymentOutboxEvent pending = event(5L, "e-5",
                new PaymentRefundCompensationEvent("R-5", "P-5",
                        PaymentOrderGateway.BIZ_NORMAL, "N-5"));
        when(outboxRepository.findByEventId("e-5")).thenReturn(Optional.of(pending));
        when(outboxRepository.findByEventId("missing")).thenReturn(Optional.empty());

        assertThat(service().processEvent("e-5")).isTrue();
        assertThat(service().processEvent("missing")).isFalse();
        assertThat(service().processEvent(null)).isFalse();

        verify(refundStockPort).restore(PaymentOrderGateway.BIZ_NORMAL, "N-5");
        verify(outboxRepository).markSent(5L);
    }

    private PaymentOutboxEvent event(long id, String eventId,
                                     PaymentRefundCompensationEvent payload) throws Exception {
        return new PaymentOutboxEvent(id, eventId, "REFUND_COMPENSATION",
                objectMapper.writeValueAsString(payload), 0, 0,
                LocalDateTime.now(), null, LocalDateTime.now(), null);
    }
}
