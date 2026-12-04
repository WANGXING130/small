package com.mall.seckill.consumer;

import com.mall.seckill.core.properties.SeckillProperties;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class OrderCloseDlqConsumerConfigurationTest {

    private final SeckillProperties properties = new SeckillProperties();

    @Test
    void shouldClassifySeckillDlqTopic() {
        String topic = "%DLQ%" + properties.getClose().getSeckillConsumerGroup();

        assertThat(OrderCloseDlqConsumerConfiguration.resolveBizType(topic, properties))
                .isEqualTo(2);
    }

    @Test
    void shouldClassifyNormalDlqTopic() {
        String topic = "%DLQ%" + properties.getClose().getNormalConsumerGroup();

        assertThat(OrderCloseDlqConsumerConfiguration.resolveBizType(topic, properties))
                .isEqualTo(1);
    }

    @Test
    void shouldDefaultToNormalForUnknownTopic() {
        assertThat(OrderCloseDlqConsumerConfiguration.resolveBizType("OTHER", properties))
                .isEqualTo(1);
    }
}
