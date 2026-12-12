package com.mall.seckill.consumer;

import com.mall.infra.properties.CloseProperties;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class OrderCloseDlqConsumerConfigurationTest {

    private final CloseProperties properties = new CloseProperties();

    @Test
    void shouldClassifySeckillDlqTopic() {
        String topic = "%DLQ%" + properties.getSeckillConsumerGroup();

        assertThat(OrderCloseDlqConsumerConfiguration.resolveBizType(topic, properties))
                .isEqualTo(2);
    }

    @Test
    void shouldClassifyNormalDlqTopic() {
        String topic = "%DLQ%" + properties.getNormalConsumerGroup();

        assertThat(OrderCloseDlqConsumerConfiguration.resolveBizType(topic, properties))
                .isEqualTo(1);
    }

    @Test
    void shouldDefaultToNormalForUnknownTopic() {
        assertThat(OrderCloseDlqConsumerConfiguration.resolveBizType("OTHER", properties))
                .isEqualTo(1);
    }
}
