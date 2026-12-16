package com.mall.seckill.consumer;

import com.mall.close.api.port.NormalOrderClosePort;
import com.mall.commerce.remote.HttpNormalOrderCloseAdapter;
import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * commerce 切流窗口的真实开关组合：只启动普通关单与普通 DLQ 消费，
 * 秒杀建单/秒杀关单/秒杀 DLQ 均不创建，避免与 mall-seckill 双消费。
 */
@SpringBootTest(properties = {
        "spring.flyway.enabled=false",
        "seckill.attempt.startup-check=false",
        "seckill.mq.enabled=true",
        "seckill.mq.consumer-enabled=true",
        "seckill.mq.order-create-consumer-enabled=false",
        "seckill.close.mq-enabled=true",
        "seckill.close.consumer-auto-start=false",
        "seckill.close.normal-consumer-enabled=true",
        "seckill.close.seckill-consumer-enabled=false",
        "seckill.close.normal-dlq-consumer-enabled=true",
        "seckill.close.seckill-dlq-consumer-enabled=false",
        "commerce.remote.enabled=true",
        "commerce.remote.base-url=http://localhost:65535",
        "commerce.internal.token=test-token"
})
class CommerceWindowConsumerContextTest {

    @Autowired
    private ApplicationContext context;

    @Test
    void shouldOnlyCreateNormalCloseAndNormalDlqConsumers() {
        Map<String, DefaultMQPushConsumer> consumers =
                context.getBeansOfType(DefaultMQPushConsumer.class);
        assertThat(consumers).hasSize(2);
        assertThat(consumers.keySet()).containsExactlyInAnyOrder(
                "normalOrderCloseConsumer", "orderCloseDlqConsumer");

        DefaultMQPushConsumer normal = consumers.get("normalOrderCloseConsumer");
        assertThat(normal.getConsumerGroup()).isEqualTo("order-close-normal-group");
        assertThat(normal.getDefaultMQPushConsumerImpl().getSubscriptionInner().keySet())
                .containsOnly("ORDER_CLOSE_NORMAL");

        DefaultMQPushConsumer dlq = consumers.get("orderCloseDlqConsumer");
        assertThat(dlq.getConsumerGroup()).isEqualTo("order-close-dlq-group");
        assertThat(dlq.getDefaultMQPushConsumerImpl().getSubscriptionInner().keySet())
                .containsOnly("%DLQ%order-close-normal-group")
                .doesNotContain("%DLQ%order-close-seckill-group",
                        "ORDER_CLOSE_SECKILL", "SECKILL_ORDER_CREATE");

        assertThat(context.getBean(NormalOrderClosePort.class))
                .isInstanceOf(HttpNormalOrderCloseAdapter.class);
    }
}
