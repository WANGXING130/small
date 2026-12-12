package com.mall.seckill.core.mq;

import com.mall.seckill.core.message.SeckillOrderMessage;

/**
 * 秒杀建单消息发布端口。
 *
 * <p>生产环境使用 RocketMQ 实现；本地无 MQ 时降级为同步本地处理器，
 * 便于快速验证核心链路。</p>
 */
public interface SeckillMessagePublisher {

    void publish(SeckillOrderMessage message);
}
