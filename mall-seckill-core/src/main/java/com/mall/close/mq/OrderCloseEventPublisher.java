package com.mall.close.mq;

import com.mall.close.event.OrderCreatedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 订单事务提交后再投递延迟关单消息，避免订单回滚但消息已发出。
 */
@Component
public class OrderCloseEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(OrderCloseEventPublisher.class);

    private final OrderCloseMessagePublisher publisher;

    public OrderCloseEventPublisher(OrderCloseMessagePublisher publisher) {
        this.publisher = publisher;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onOrderCreated(OrderCreatedEvent event) {
        try {
            publisher.publish(event);
        } catch (RuntimeException e) {
            // 发送失败不阻塞下单，兜底 Job 会补关
            log.error("publish order close message failed, fallback job will close. orderNo={}",
                    event.orderNo(), e);
        }
    }
}
