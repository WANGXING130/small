package com.mall.close.mq;

import com.mall.close.event.OrderCreatedEvent;
import com.mall.infra.properties.CloseProperties;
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
    private static final long START_RETRY_MILLIS = 30_000L;

    private final SeckillProperties seckillProperties;
    private final CloseProperties closeProperties;
    private volatile DefaultMQProducer producer;
    private volatile long nextStartAttemptAt;

    public RocketMqOrderClosePublisher(SeckillProperties seckillProperties,
                                       CloseProperties closeProperties) {
        this.seckillProperties = seckillProperties;
        this.closeProperties = closeProperties;
    }

    @Override
    public void afterPropertiesSet() {
        try {
            producer();
            log.info("order close producer started. group={}",
                    closeProperties.getProducerGroup());
        } catch (RuntimeException e) {
            // MQ 不可用时不阻塞应用启动；后续发送会按间隔重试，消息由兜底 Job 补
            log.error("order close producer start failed, will retry on publish", e);
        }
    }

    /**
     * 懒启动 + 失败重试：broker 启动晚于应用时，不需要重启应用即可恢复投递。
     */
    private DefaultMQProducer producer() {
        DefaultMQProducer current = producer;
        if (current != null) {
            return current;
        }
        synchronized (this) {
            if (producer != null) {
                return producer;
            }
            long now = System.currentTimeMillis();
            if (now < nextStartAttemptAt) {
                throw new IllegalStateException("order close producer is not started, retry later");
            }
            nextStartAttemptAt = now + START_RETRY_MILLIS;

            DefaultMQProducer created = new DefaultMQProducer(
                    closeProperties.getProducerGroup());
            created.setNamesrvAddr(seckillProperties.getMq().getNamesrv());
            created.setSendMsgTimeout(3000);
            created.setRetryTimesWhenSendFailed(1);
            try {
                created.start();
                producer = created;
                return created;
            } catch (Exception e) {
                created.shutdown();
                throw new IllegalStateException("order close producer start failed", e);
            }
        }
    }

    @Override
    public void publish(OrderCreatedEvent event) {
        long delaySeconds = Duration.between(LocalDateTime.now(), event.expireTime()).getSeconds();
        publish(event.bizType(), event.orderNo(), Math.max(1, delaySeconds));
    }

    @Override
    public void publish(int bizType, String orderNo, long delaySeconds) {
        DefaultMQProducer p = producer();
        String topic = bizType == OrderCreatedEvent.BIZ_SECKILL
                ? closeProperties.getSeckillTopic()
                : closeProperties.getNormalTopic();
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
