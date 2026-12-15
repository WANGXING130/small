package com.mall.payment.entity;

import java.time.LocalDateTime;

/**
 * 支付退款事务后补偿 outbox 事件。status: 0 待处理、1 已处理、2 死信。
 */
public record PaymentOutboxEvent(
        long id,
        String eventId,
        String eventType,
        String payload,
        int status,
        int retryCount,
        LocalDateTime nextRetryAt,
        String lastError,
        LocalDateTime createdAt,
        LocalDateTime sentAt,
        String claimedBy,
        LocalDateTime claimedAt) {
}
