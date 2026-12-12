package com.mall.seckill.consumer;

import com.mall.close.repository.OrderCloseDeadRepository;
import com.mall.infra.properties.CloseProperties;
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
 * 关单 DLQ 消费者：记录死信并告警，后续可人工重放。
 */
@Configuration
@ConditionalOnProperty(prefix = "seckill.close", name = "mq-enabled", havingValue = "true")
public class OrderCloseDlqConsumerConfiguration {

    private static final Logger log = LoggerFactory.getLogger(OrderCloseDlqConsumerConfiguration.class);

    @Bean(destroyMethod = "shutdown")
    public DefaultMQPushConsumer orderCloseDlqConsumer(SeckillProperties seckillProperties,
                                                       CloseProperties closeProperties,
                                                       OrderCloseDeadRepository deadRepository,
                                                       MeterRegistry meterRegistry)
            throws MQClientException {
        String group = closeProperties.getDlqConsumerGroup();
        DefaultMQPushConsumer consumer = new DefaultMQPushConsumer(group);
        consumer.setNamesrvAddr(seckillProperties.getMq().getNamesrv());
        consumer.subscribe("%DLQ%" + closeProperties.getNormalConsumerGroup(), "*");
        consumer.subscribe("%DLQ%" + closeProperties.getSeckillConsumerGroup(), "*");
        consumer.setConsumeThreadMin(1);
        consumer.setConsumeThreadMax(4);
        consumer.registerMessageListener((MessageListenerConcurrently) (messages, context) -> {
            for (MessageExt message : messages) {
                String topic = message.getTopic();
                String orderNo = new String(message.getBody(), StandardCharsets.UTF_8);
                int bizType = resolveBizType(topic, closeProperties);
                deadRepository.insertIgnore(message.getMsgId(), topic, bizType, orderNo,
                        orderNo, "DLQ");
                meterRegistry.counter("order_close_dlq_total",
                        "bizType", String.valueOf(bizType)).increment();
                log.error("order close message moved to DLQ. topic={}, msgId={}, orderNo={}",
                        topic, message.getMsgId(), orderNo);
            }
            return ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
        });
        consumer.start();
        log.info("order close DLQ consumer started. group={}", group);
        return consumer;
    }

    /**
     * DLQ topic 由消费组名生成，秒杀组名是小写；必须精确比较，避免误判为普通订单。
     */
    static int resolveBizType(String topic, CloseProperties closeProperties) {
        String seckillDlqTopic = "%DLQ%" + closeProperties.getSeckillConsumerGroup();
        return seckillDlqTopic.equals(topic) ? 2 : 1;
    }
}
