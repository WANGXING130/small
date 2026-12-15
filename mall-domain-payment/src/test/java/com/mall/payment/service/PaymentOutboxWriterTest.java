package com.mall.payment.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall.payment.repository.PaymentOutboxEventRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class PaymentOutboxWriterTest {

    @Mock
    private PaymentOutboxEventRepository outboxRepository;

    @Test
    void shouldAppendSerializedRefundCompensationEvent() throws Exception {
        ObjectMapper objectMapper = new ObjectMapper();
        PaymentOutboxWriter writer = new PaymentOutboxWriter(outboxRepository, objectMapper);

        String eventId = writer.appendRefundCompensation("R-1", "P-1",
                PaymentOrderGateway.BIZ_SECKILL, "S-1");

        ArgumentCaptor<String> eventIdCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> payloadCaptor = ArgumentCaptor.forClass(String.class);
        verify(outboxRepository).append(eventIdCaptor.capture(),
                eq(PaymentOutboxWriter.EVENT_TYPE_REFUND_COMPENSATION), payloadCaptor.capture());
        // outbox writer only appends inside the local transaction; relay handles dispatch
        assertThat(eventId).isEqualTo(eventIdCaptor.getValue());
        assertThat(eventId).isNotBlank();

        JsonNode payload = objectMapper.readTree(payloadCaptor.getValue());
        assertThat(payload.path("refundNo").asText()).isEqualTo("R-1");
        assertThat(payload.path("payNo").asText()).isEqualTo("P-1");
        assertThat(payload.path("bizType").asInt()).isEqualTo(PaymentOrderGateway.BIZ_SECKILL);
        assertThat(payload.path("orderNo").asText()).isEqualTo("S-1");
    }
}
