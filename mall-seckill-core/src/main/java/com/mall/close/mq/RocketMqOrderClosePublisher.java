package com.mall.close.mq;

import com.mall.close.event.OrderCreatedEvent;
import com.mall.seckill.core.properties.SeckillProperties;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.common.message.Message;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;

/**
 * RocketMQ 定时消息实现：普通订单和秒杀订单各用一个 topic。
 */
@Component
@ConditionalOnProperty(prefix = "seckill.close", name = "mq-enabled", havingValue = "true")
public class RocketMqOrderClosePublisher
        implements OrderCloseMessagePublisher, InitializingBean, DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(RocketMqOrderClosePublisher.class);
    private static final String TAG = "CLOSE";

    private final SeckillProperties properties;
    private volatile DefaultMQProducer producer;

    public RocketMqOrderClosePublisher(SeckillProperties properties) {
        this.properties = properties;
    }

    @Override
    public void afterPropertiesSet() {
        DefaultMQProducer p = new DefaultMQProducer(properties.getClose().getProducerGroup());
        p.setNamesrvAddr(properties.getMq().getNamesrv());
        p.setSendMsgTimeout(3000);
        p.setRetryTimesWhenSendFailed(1);
        try {
            p.start();
            this.producer = p;
        } catch (Exception e) {
            // MQ 不可用时不阻塞应用启动，消息由兜底 Job 补
            log.error("order close producer start failed, fallback job will close orders", e);
        }
    }

    @Override
    public void publish(OrderCreatedEvent event) {
        long delaySeconds = Duration.between(LocalDateTime.now(), event.expireTime()).getSeconds();
        publish(event.bizType(), event.orderNo(), Math.max(1, delaySeconds));
    }

    @Override
    public void publish(int bizType, String orderNo, long delaySeconds) {
        DefaultMQProducer p = producer;
        if (p == null) {
            throw new IllegalStateException("order close producer is not started");
        }
        String topic = bizType == OrderCreatedEvent.BIZ_SECKILL
                ? properties.getClose().getSeckillTopic()
                : properties.getClose().getNormalTopic();
        try {
            Message message = new Message(topic, TAG, orderNo,
                    orderNo.getBytes(StandardCharsets.UTF_8));
            message.setKeys(orderNo);
            message.setDelayTimeSec(Math.max(1, delaySeconds));
            SendResult result = p.send(message);
            if (result.getSendStatus() != SendStatus.SEND_OK) {
                throw new IllegalStateException("unexpected send status: " + result.getSendStatus());
            }
        } catch (Exception e) {
            throw new IllegalStateException(
                    "failed to publish order close message: bizType=" + bizType + ", orderNo=" + orderNo,
                    e);
        }
    }

    @Override
    public void destroy() {
        DefaultMQProducer p = producer;
        if (p != null) {
            p.shutdown();
        }
    }
}
