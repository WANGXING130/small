package com.mall.close.mq;

import com.mall.close.event.OrderCreatedEvent;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * MQ 关闭时的空实现：订单由兜底 Job 关闭。
 */
@Component
@ConditionalOnProperty(prefix = "seckill.close", name = "mq-enabled",
        havingValue = "false", matchIfMissing = true)
public class NoopOrderClosePublisher implements OrderCloseMessagePublisher {

    @Override
    public void publish(OrderCreatedEvent event) {
        // no-op
    }

    @Override
    public void publish(int bizType, String orderNo, long delaySeconds) {
        // no-op
    }
}
