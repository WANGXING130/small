package com.mall.close.mq;

import com.mall.close.event.OrderCreatedEvent;

/**
 * 延迟关单消息发布端口。
 */
public interface OrderCloseMessagePublisher {

    void publish(OrderCreatedEvent event);

    /**
     * 未到期时按剩余时间重新投递。
     */
    void publish(int bizType, String orderNo, long delaySeconds);
}
