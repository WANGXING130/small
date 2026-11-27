package com.mall.seckill.consumer;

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

@Configuration
@ConditionalOnProperty(prefix = "seckill.mq", name = {"enabled", "consumer-enabled"}, havingValue = "true")
public class RocketMqConsumerConfiguration {

    private static final Logger log = LoggerFactory.getLogger(RocketMqConsumerConfiguration.class);

    @Bean(destroyMethod = "shutdown")
    public DefaultMQPushConsumer seckillOrderConsumer(SeckillProperties properties,
                                                       SeckillMessageListener listener)
            throws MQClientException {
        DefaultMQPushConsumer consumer = new DefaultMQPushConsumer(properties.getMq().getConsumerGroup());
        consumer.setNamesrvAddr(properties.getMq().getNamesrv());
        consumer.subscribe(properties.getMq().getTopic(), "*");
        consumer.setConsumeThreadMin(4);
        consumer.setConsumeThreadMax(16);
        consumer.registerMessageListener((MessageListenerConcurrently) (messages, context) -> {
            for (MessageExt message : messages) {
                try {
                    listener.onMessage(new String(message.getBody(), StandardCharsets.UTF_8));
                } catch (Exception e) {
                    log.error("consume seckill message failed, msgId={}, will retry later",
                            message.getMsgId(), e);
                    return ConsumeConcurrentlyStatus.RECONSUME_LATER;
                }
            }
            return ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
        });
        consumer.start();
        log.info("RocketMQ consumer started. topic={}, group={}, namesrv={}",
                properties.getMq().getTopic(), properties.getMq().getConsumerGroup(),
                properties.getMq().getNamesrv());
        return consumer;
    }
}
