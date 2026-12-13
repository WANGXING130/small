package com.mall.close.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall.close.api.port.OrderCloseEventOutboxPort;
import com.mall.close.event.OrderCreatedEvent;
import com.mall.close.repository.OutboxEventRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.UUID;

/**
 * 建单事务内写关单事件，保证 DB 提交与事件落库原子。
 */
@Service
@RequiredArgsConstructor
public class OrderCloseOutboxWriter implements OrderCloseEventOutboxPort {

    static final String EVENT_TYPE = "ORDER_CREATED";

    private final OutboxEventRepository outboxRepository;
    private final ObjectMapper objectMapper;

    @Override
    public void append(OrderCreatedEvent event) {
        try {
            String payload = objectMapper.writeValueAsString(event);
            outboxRepository.append(UUID.randomUUID().toString(), EVENT_TYPE, payload);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("failed to serialize order close event: "
                    + event.orderNo(), e);
        }
    }
}
