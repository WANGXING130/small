package com.mall.payment.repository;

import com.mall.payment.entity.PaymentOutboxEvent;
import com.mall.payment.repository.mapper.PaymentOutboxEventMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 支付退款补偿 outbox 仓储。
 */
@Repository
@RequiredArgsConstructor
public class PaymentOutboxEventRepository {

    private static final int MAX_ERROR_LENGTH = 240;

    private final PaymentOutboxEventMapper mapper;

    public void append(String eventId, String eventType, String payload) {
        mapper.insert(eventId, eventType, payload);
    }

    public Optional<PaymentOutboxEvent> findByEventId(String eventId) {
        return Optional.ofNullable(mapper.findByEventId(eventId));
    }

    public List<PaymentOutboxEvent> findPending(LocalDateTime now, LocalDateTime staleBefore,
                                                int limit) {
        return mapper.findPending(now, staleBefore, limit);
    }

    public int claim(long id, String workerId, LocalDateTime now, LocalDateTime staleBefore) {
        return mapper.claim(id, workerId, now, staleBefore);
    }

    public int countByStatus(int status) {
        return mapper.countByStatus(status);
    }

    public int markSent(long id) {
        return mapper.markSent(id);
    }

    public int markRetry(long id, LocalDateTime nextRetryAt, String error, int maxAttempts) {
        return mapper.markRetry(id, nextRetryAt, truncateError(error), maxAttempts);
    }

    static String truncateError(String error) {
        if (error == null) {
            return null;
        }
        return error.length() <= MAX_ERROR_LENGTH ? error : error.substring(0, MAX_ERROR_LENGTH);
    }
}
