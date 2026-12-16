package com.mall.seckill.consumer;

import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 按 topic 独立开关：所有消费者关闭时，即使 mq-enabled=true 也不应创建 MQ consumer，
 * 便于 commerce 切流时只开启普通关单消费者，避免与 mall-seckill 双消费。
 */
@SpringBootTest(properties = {
        "spring.flyway.enabled=false",
        "seckill.attempt.startup-check=false",
        "seckill.mq.enabled=true",
        "seckill.mq.consumer-enabled=true",
        "seckill.mq.order-create-consumer-enabled=false",
        "seckill.close.mq-enabled=true",
        "seckill.close.normal-consumer-enabled=false",
        "seckill.close.seckill-consumer-enabled=false",
        "seckill.close.normal-dlq-consumer-enabled=false",
        "seckill.close.seckill-dlq-consumer-enabled=false"
})
class ConsumerSwitchContextTest {

    @Autowired
    private ApplicationContext context;

    @Test
    void allDisabledSwitchesShouldCreateNoMqConsumers() {
        assertThat(context.getBeansOfType(DefaultMQPushConsumer.class)).isEmpty();
    }
}
