package com.mall.seckill.consumer;

import com.mall.infra.properties.CloseProperties;
import com.mall.seckill.core.properties.SeckillProperties;
import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus;
import org.apache.rocketmq.client.consumer.listener.MessageListenerConcurrently;
import org.apache.rocketmq.client.exception.MQClientException;
import org.apache.rocketmq.common.message.MessageExt;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.nio.charset.StandardCharsets;

/**
 * 延迟关单消费者：普通订单和秒杀订单各一个 topic / consumer group。
 */
@Configuration
@ConditionalOnProperty(prefix = "seckill.close", name = "mq-enabled", havingValue = "true")
public class OrderCloseConsumerConfiguration {

    private static final Logger log = LoggerFactory.getLogger(OrderCloseConsumerConfiguration.class);

    @Bean(destroyMethod = "shutdown")
    @ConditionalOnProperty(prefix = "seckill.close", name = "normal-consumer-enabled",
            havingValue = "true", matchIfMissing = true)
    public DefaultMQPushConsumer normalOrderCloseConsumer(SeckillProperties seckillProperties,
                                                          CloseProperties closeProperties,
                                                          OrderCloseMessageListener listener)
            throws MQClientException {
        return build(seckillProperties, closeProperties, listener, 1,
                closeProperties.getNormalConsumerGroup(),
                closeProperties.getNormalTopic());
    }

    @Bean(destroyMethod = "shutdown")
    @ConditionalOnProperty(prefix = "seckill.close", name = "seckill-consumer-enabled",
            havingValue = "true", matchIfMissing = true)
    public DefaultMQPushConsumer seckillOrderCloseConsumer(SeckillProperties seckillProperties,
                                                           CloseProperties closeProperties,
                                                           OrderCloseMessageListener listener)
            throws MQClientException {
        return build(seckillProperties, closeProperties, listener, 2,
                closeProperties.getSeckillConsumerGroup(),
                closeProperties.getSeckillTopic());
    }

    private DefaultMQPushConsumer build(SeckillProperties seckillProperties,
                                        CloseProperties closeProperties,
                                        OrderCloseMessageListener listener,
                                        int bizType, String group, String topic)
            throws MQClientException {
        DefaultMQPushConsumer consumer = new DefaultMQPushConsumer(group);
        consumer.setNamesrvAddr(seckillProperties.getMq().getNamesrv());
        consumer.subscribe(topic, "*");
        consumer.setConsumeThreadMin(4);
        consumer.setConsumeThreadMax(16);
        consumer.setMaxReconsumeTimes(closeProperties.getMaxReconsumeTimes());
        consumer.registerMessageListener((MessageListenerConcurrently) (messages, context) -> {
            for (MessageExt message : messages) {
                String orderNo = new String(message.getBody(), StandardCharsets.UTF_8);
                ConsumeConcurrentlyStatus status = listener.handle(bizType, orderNo);
                if (status == ConsumeConcurrentlyStatus.RECONSUME_LATER) {
                    return status;
                }
            }
            return ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
        });
        consumer.start();
        log.info("order close consumer started. group={}, topic={}, bizType={}", group, topic, bizType);
        return consumer;
    }
}
