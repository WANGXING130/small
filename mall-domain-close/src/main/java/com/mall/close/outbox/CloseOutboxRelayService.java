package com.mall.close.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall.close.entity.OutboxEvent;
import com.mall.close.event.OrderCreatedEvent;
import com.mall.close.mq.OrderCloseMessagePublisher;
import com.mall.close.repository.OutboxEventRepository;
import com.mall.infra.properties.CloseProperties;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/**
 * outbox relay：扫描待投递事件，发送延迟关单消息；成功后标记，失败退避重试，超限进入死信。
 * 发送成功但标记失败时，重复消息由关单消费者的幂等处理兜底。
 */
@Service
@RequiredArgsConstructor
public class CloseOutboxRelayService {

    private static final Logger log = LoggerFactory.getLogger(CloseOutboxRelayService.class);

    private final OutboxEventRepository outboxRepository;
    private final OrderCloseMessagePublisher publisher;
    private final ObjectMapper objectMapper;
    private final CloseProperties properties;

    /**
     * @return 本轮成功投递数量
     */
    public int relay(int limit) {
        List<OutboxEvent> batch = outboxRepository.findPending(
                LocalDateTime.now(), Math.max(1, limit));
        int sent = 0;
        for (OutboxEvent event : batch) {
            try {
                OrderCreatedEvent payload = objectMapper.readValue(
                        event.payload(), OrderCreatedEvent.class);
                long delaySeconds = delaySeconds(payload);
                publisher.publish(payload.bizType(), payload.orderNo(), delaySeconds);
                outboxRepository.markSent(event.id());
                sent++;
            } catch (Exception e) {
                outboxRepository.markRetry(event.id(),
                        LocalDateTime.now().plusSeconds(properties.getOutboxBackoffSeconds()),
                        e.getMessage(), properties.getOutboxMaxAttempts());
                log.warn("order close outbox relay failed, retry later. eventId={}, orderNo={}",
                        event.eventId(), event.payload(), e);
            }
        }
        return sent;
    }

    private static long delaySeconds(OrderCreatedEvent payload) {
        if (payload.expireTime() == null) {
            return 1L;
        }
        return Math.max(1L, Duration.between(LocalDateTime.now(), payload.expireTime()).getSeconds());
    }
}
