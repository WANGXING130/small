package com.mall.seckill.consumer;

import com.mall.close.mq.OrderCloseEventPublisher;
import com.mall.close.mq.OrderCloseMessagePublisher;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 装配冒烟：扫描切片漏掉 close.mq 时，OrderCloseMessageListener 会因缺少
 * OrderCloseMessagePublisher 启动失败；同时秒杀建单后的延迟关单事件也无法投递。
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
    private OrderCloseMessagePublisher closePublisher;

    @Autowired
    private OrderCloseEventPublisher closeEventPublisher;

    @Test
    void contextLoadsWithCloseBeans() {
        assertThat(closePublisher).isNotNull();
        assertThat(closeEventPublisher).isNotNull();
    }
}
