package com.mall.seckill.consumer;

import com.mall.close.mq.OrderCloseEventPublisher;
import com.mall.close.mq.OrderCloseMessagePublisher;
import com.mall.seckill.core.mq.SeckillMessagePublisher;
import com.mall.seckill.core.service.close.SeckillCancelService;
import com.mall.seckill.core.service.order.SeckillOrderMessageHandler;
import com.mall.seckill.core.service.refund.SeckillRefundStateService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 装配冒烟：consumer 需要 close.mq（延迟关单投递）与建单/关单服务，
 * 但不应创建退款状态服务和秒杀建单消息生产者。
 */
@SpringBootTest(properties = {
        "spring.flyway.enabled=false",
        "seckill.mq.enabled=false",
        "seckill.mq.consumer-enabled=false",
        "seckill.close.mq-enabled=false",
        "seckill.attempt.startup-check=false"
})
class ConsumerContextTest {

    @Autowired
    private ApplicationContext context;

    @Autowired
    private OrderCloseMessagePublisher closePublisher;

    @Autowired
    private OrderCloseEventPublisher closeEventPublisher;

    @Autowired
    private SeckillOrderMessageHandler messageHandler;

    @Autowired
    private SeckillCancelService cancelService;

    @Test
    void contextLoadsWithConsumerSlice() {
        assertThat(closePublisher).isNotNull();
        assertThat(closeEventPublisher).isNotNull();
        assertThat(messageHandler).isNotNull();
        assertThat(cancelService).isNotNull();

        assertThat(context.getBeanProvider(SeckillRefundStateService.class).getIfAvailable())
                .isNull();
        assertThat(context.getBeanProvider(SeckillMessagePublisher.class).getIfAvailable())
                .isNull();
    }
}
