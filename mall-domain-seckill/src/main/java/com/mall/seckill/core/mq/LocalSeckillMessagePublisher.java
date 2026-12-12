package com.mall.seckill.core.mq;

import com.mall.seckill.core.message.SeckillOrderMessage;

import com.mall.seckill.core.service.order.SeckillOrderMessageHandler;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 本地无 MQ 的降级实现：同步调用消费者逻辑，便于单机演示与联调。
 * 生产环境必须使用 RocketMQ 实现。
 */
@Component
@ConditionalOnProperty(prefix = "seckill.mq", name = "enabled", havingValue = "false", matchIfMissing = true)
public class LocalSeckillMessagePublisher implements SeckillMessagePublisher {

    private final SeckillOrderMessageHandler handler;

    public LocalSeckillMessagePublisher(SeckillOrderMessageHandler handler) {
        this.handler = handler;
    }

    @Override
    public void publish(SeckillOrderMessage message) {
        handler.handle(message);
    }
}
