package com.mall.seckill.core.mq;

import com.mall.seckill.core.message.SeckillMessageCodec;

import com.mall.seckill.core.message.SeckillOrderMessage;

import com.mall.seckill.core.properties.SeckillProperties;
import org.apache.rocketmq.client.exception.MQClientException;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.common.message.Message;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

/**
 * RocketMQ 生产者实现，由 seckill.mq.enabled=true 启用。
 */
@Component
@ConditionalOnProperty(prefix = "seckill.mq", name = "enabled", havingValue = "true")
public class RocketMqSeckillMessagePublisher
        implements SeckillMessagePublisher, InitializingBean, DisposableBean {

    private final SeckillProperties properties;
    private final SeckillMessageCodec codec;
    private volatile DefaultMQProducer producer;

    public RocketMqSeckillMessagePublisher(SeckillProperties properties, SeckillMessageCodec codec) {
        this.properties = properties;
        this.codec = codec;
    }

    @Override
    public void afterPropertiesSet() throws MQClientException {
        DefaultMQProducer p = new DefaultMQProducer(properties.getMq().getProducerGroup());
        p.setNamesrvAddr(properties.getMq().getNamesrv());
        p.setSendMsgTimeout(3000);
        // DCL 版：发送失败不回滚、不重试，保持 PENDING；由人工/对账处理
        p.setRetryTimesWhenSendFailed(0);
        p.start();
        this.producer = p;
    }

    @Override
    public void publish(SeckillOrderMessage message) {
        DefaultMQProducer p = producer;
        if (p == null) {
            throw new IllegalStateException("RocketMQ producer is not started");
        }
        try {
            Message rocketMessage = new Message(
                    properties.getMq().getTopic(),
                    "CREATE",
                    message.activityId() + ":" + message.skuId(),
                    codec.encode(message).getBytes(StandardCharsets.UTF_8));
            SendResult result = p.send(rocketMessage);
            if (result.getSendStatus() != SendStatus.SEND_OK) {
                throw new IllegalStateException("unexpected RocketMQ send status: " + result.getSendStatus());
            }
        } catch (Exception e) {
            throw new IllegalStateException("failed to publish seckill message: " + message, e);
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
