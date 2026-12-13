package com.mall.close.api.port;

import com.mall.close.event.OrderCreatedEvent;

/**
 * 建单事务内写关单事件 outbox 的端口，由 close 域实现。
 */
public interface OrderCloseEventOutboxPort {

    void append(OrderCreatedEvent event);
}
