package com.mall.payment.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall.payment.repository.PaymentOutboxEventRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.UUID;

/**
 * 退款本地事务内写 payment_outbox_event，保证退款记录与补偿任务原子落库。
 */
@Service
@RequiredArgsConstructor
public class PaymentOutboxWriter {

    static final String EVENT_TYPE_REFUND_COMPENSATION = "REFUND_COMPENSATION";

    private final PaymentOutboxEventRepository outboxRepository;
    private final ObjectMapper objectMapper;

    public String appendRefundCompensation(String refundNo, String payNo,
                                           int bizType, String orderNo) {
        String eventId = UUID.randomUUID().toString();
        try {
            String payload = objectMapper.writeValueAsString(
                    new PaymentRefundCompensationEvent(refundNo, payNo, bizType, orderNo));
            outboxRepository.append(eventId, EVENT_TYPE_REFUND_COMPENSATION, payload);
            return eventId;
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("failed to serialize payment refund compensation: "
                    + refundNo, e);
        }
    }
}
