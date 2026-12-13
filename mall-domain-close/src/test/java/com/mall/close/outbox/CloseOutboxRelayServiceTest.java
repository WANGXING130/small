package com.mall.close.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall.close.entity.OutboxEvent;
import com.mall.close.event.OrderCreatedEvent;
import com.mall.close.mq.OrderCloseMessagePublisher;
import com.mall.close.repository.OutboxEventRepository;
import com.mall.infra.properties.CloseProperties;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CloseOutboxRelayServiceTest {

    @Mock
    private OutboxEventRepository outboxRepository;
    @Mock
    private OrderCloseMessagePublisher publisher;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    private final CloseProperties properties = new CloseProperties();
    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
    private CloseOutboxRelayService service;

    @BeforeEach
    void setUp() {
        service = new CloseOutboxRelayService(outboxRepository, publisher, objectMapper,
                properties, meterRegistry);
    }

    @Test
    void shouldRelayPendingEventAndMarkSent() throws Exception {
        LocalDateTime expire = LocalDateTime.now().plusMinutes(5);
        OutboxEvent event = event(1L, new OrderCreatedEvent(
                "N-1", OrderCreatedEvent.BIZ_NORMAL, expire));
        when(outboxRepository.findPending(any(LocalDateTime.class), eq(100)))
                .thenReturn(List.of(event));

        int sent = service.relay(100);

        org.assertj.core.api.Assertions.assertThat(sent).isEqualTo(1);
        verify(publisher).publish(eq(OrderCreatedEvent.BIZ_NORMAL), eq("N-1"), anyLong());
        verify(outboxRepository).markSent(1L);
        org.assertj.core.api.Assertions.assertThat(
                meterRegistry.counter("close_outbox_relayed_total").count()).isEqualTo(1.0);
    }

    @Test
    void shouldRetryWhenPublishFails() throws Exception {
        OutboxEvent event = event(2L, new OrderCreatedEvent(
                "N-2", OrderCreatedEvent.BIZ_SECKILL, LocalDateTime.now().plusMinutes(5)));
        when(outboxRepository.findPending(any(LocalDateTime.class), eq(100)))
                .thenReturn(List.of(event));
        org.mockito.Mockito.doThrow(new IllegalStateException("broker down"))
                .when(publisher).publish(eq(OrderCreatedEvent.BIZ_SECKILL), eq("N-2"), anyLong());

        int sent = service.relay(100);

        org.assertj.core.api.Assertions.assertThat(sent).isZero();
        verify(outboxRepository, never()).markSent(anyLong());
        verify(outboxRepository).markRetry(eq(2L), any(LocalDateTime.class),
                anyString(), eq(properties.getOutboxMaxAttempts()));
        org.assertj.core.api.Assertions.assertThat(
                meterRegistry.counter("close_outbox_retry_total").count()).isEqualTo(1.0);
    }

    @Test
    void shouldRecordDeadMetricAfterMaxAttempts() throws Exception {
        OutboxEvent event = event(4L, new OrderCreatedEvent(
                "N-4", OrderCreatedEvent.BIZ_NORMAL, LocalDateTime.now().plusMinutes(5)),
                properties.getOutboxMaxAttempts() - 1);
        when(outboxRepository.findPending(any(LocalDateTime.class), eq(100)))
                .thenReturn(List.of(event));
        org.mockito.Mockito.doThrow(new IllegalStateException("broker down"))
                .when(publisher).publish(eq(OrderCreatedEvent.BIZ_NORMAL), eq("N-4"), anyLong());

        service.relay(100);

        org.assertj.core.api.Assertions.assertThat(
                meterRegistry.counter("close_outbox_dead_total").count()).isEqualTo(1.0);
        verify(outboxRepository).markRetry(eq(4L), any(LocalDateTime.class),
                anyString(), eq(properties.getOutboxMaxAttempts()));
    }

    @Test
    void shouldRetryWhenPayloadInvalid() {
        OutboxEvent event = new OutboxEvent(3L, "e-3", OrderCloseOutboxWriter.EVENT_TYPE,
                "{bad-json", 0, 0, LocalDateTime.now(), null, LocalDateTime.now(), null);
        when(outboxRepository.findPending(any(LocalDateTime.class), eq(100)))
                .thenReturn(List.of(event));

        int sent = service.relay(100);

        org.assertj.core.api.Assertions.assertThat(sent).isZero();
        verify(outboxRepository).markRetry(eq(3L), any(LocalDateTime.class),
                anyString(), eq(properties.getOutboxMaxAttempts()));
        verify(publisher, never()).publish(org.mockito.ArgumentMatchers.anyInt(),
                anyString(), anyLong());
    }

    private OutboxEvent event(long id, OrderCreatedEvent payload) throws Exception {
        return event(id, payload, 0);
    }

    private OutboxEvent event(long id, OrderCreatedEvent payload, int retryCount) throws Exception {
        return new OutboxEvent(id, "e-" + id, OrderCloseOutboxWriter.EVENT_TYPE,
                objectMapper.writeValueAsString(payload), 0, retryCount,
                LocalDateTime.now(), null, LocalDateTime.now(), null);
    }
}
