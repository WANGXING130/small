package com.mall.close.entity;

import java.time.LocalDateTime;

/**
 * 事务性 outbox 事件。status: 0 待投递、1 已投递、2 死信。
 */
public record OutboxEvent(
        long id,
        String eventId,
        String eventType,
        String payload,
        int status,
        int retryCount,
        LocalDateTime nextRetryAt,
        String lastError,
        LocalDateTime createdAt,
        LocalDateTime sentAt) {
}
