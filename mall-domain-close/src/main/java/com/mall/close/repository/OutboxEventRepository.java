package com.mall.close.repository;

import com.mall.close.entity.OutboxEvent;
import com.mall.close.repository.mapper.OutboxEventMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

/**
 * outbox 事件仓储。
 */
@Repository
@RequiredArgsConstructor
public class OutboxEventRepository {

    private static final int MAX_ERROR_LENGTH = 240;

    private final OutboxEventMapper mapper;

    public void append(String eventId, String eventType, String payload) {
        mapper.insert(eventId, eventType, payload);
    }

    public List<OutboxEvent> findPending(LocalDateTime now, int limit) {
        return mapper.findPending(now, limit);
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
