package com.mall.close.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall.close.entity.OutboxEvent;
import com.mall.close.event.OrderCreatedEvent;
import com.mall.close.mq.OrderCloseMessagePublisher;
import com.mall.close.repository.OutboxEventRepository;
import com.mall.infra.properties.CloseProperties;
import io.micrometer.core.instrument.MeterRegistry;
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
 *
 * <p>当前按单实例使用；多实例/XXL-Job 分片时可能重复投递，需要租约或 SKIP LOCKED，
 * 重复消息由关单消费者幂等兜底。</p>
 */
@Service
@RequiredArgsConstructor
public class CloseOutboxRelayService {

    private static final Logger log = LoggerFactory.getLogger(CloseOutboxRelayService.class);

    private final OutboxEventRepository outboxRepository;
    private final OrderCloseMessagePublisher publisher;
    private final ObjectMapper objectMapper;
    private final CloseProperties properties;
    private final MeterRegistry meterRegistry;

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
                meterRegistry.counter("close_outbox_relayed_total").increment();
                sent++;
            } catch (Exception e) {
                boolean dead = event.retryCount() + 1 >= properties.getOutboxMaxAttempts();
                outboxRepository.markRetry(event.id(),
                        LocalDateTime.now().plusSeconds(properties.getOutboxBackoffSeconds()),
                        e.getMessage(), properties.getOutboxMaxAttempts());
                if (dead) {
                    meterRegistry.counter("close_outbox_dead_total").increment();
                    log.error("order close outbox event dead. eventId={}, payload={}",
                            event.eventId(), event.payload(), e);
                } else {
                    meterRegistry.counter("close_outbox_retry_total").increment();
                    log.warn("order close outbox relay failed, retry later. eventId={}, payload={}",
                            event.eventId(), event.payload(), e);
                }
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
