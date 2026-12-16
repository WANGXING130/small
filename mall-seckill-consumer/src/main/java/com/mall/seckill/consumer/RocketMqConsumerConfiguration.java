package com.mall.seckill.consumer;

import com.mall.seckill.core.properties.SeckillProperties;
import io.micrometer.core.instrument.MeterRegistry;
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
 * DCL 版：消费异常也 ACK，不做 MQ 重试；用户按“运气不好”处理。
 */
@Configuration
@ConditionalOnProperty(prefix = "seckill.mq", name = {"enabled", "consumer-enabled"}, havingValue = "true")
public class RocketMqConsumerConfiguration {

    private static final Logger log = LoggerFactory.getLogger(RocketMqConsumerConfiguration.class);

    @Bean(destroyMethod = "shutdown")
    @ConditionalOnProperty(prefix = "seckill.mq", name = "order-create-consumer-enabled",
            havingValue = "true", matchIfMissing = true)
    public DefaultMQPushConsumer seckillOrderConsumer(SeckillProperties properties,
                                                       SeckillMessageListener listener,
                                                       MeterRegistry meterRegistry)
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
                    meterRegistry.counter("mq_consume_failures_total",
                            "topic", properties.getMq().getTopic()).increment();
                    log.error("consume seckill message failed, ack anyway. msgId={}",
                            message.getMsgId(), e);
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
