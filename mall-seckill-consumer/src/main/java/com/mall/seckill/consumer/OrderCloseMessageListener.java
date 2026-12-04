package com.mall.seckill.consumer;

import com.mall.close.mq.OrderCloseMessagePublisher;
import com.mall.close.service.CloseResult;
import com.mall.close.service.OrderCloseService;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 延迟关单消费者：
 * - CLOSED/SKIPPED：ACK；
 * - NOT_DUE：按剩余时间重投后 ACK；
 * - RETRY/异常：RECONSUME_LATER，超限进 DLQ。
 */
@Component
public class OrderCloseMessageListener {

    private static final Logger log = LoggerFactory.getLogger(OrderCloseMessageListener.class);

    private final OrderCloseService closeService;
    private final OrderCloseMessagePublisher publisher;
    private final MeterRegistry meterRegistry;

    public OrderCloseMessageListener(OrderCloseService closeService,
                                     OrderCloseMessagePublisher publisher,
                                     MeterRegistry meterRegistry) {
        this.closeService = closeService;
        this.publisher = publisher;
        this.meterRegistry = meterRegistry;
    }

    public ConsumeConcurrentlyStatus handle(int bizType, String orderNo) {
        try {
            CloseResult result = closeService.close(bizType, orderNo);
            meterRegistry.counter("order_close_messages_total",
                    "bizType", String.valueOf(bizType),
                    "result", result.status().name()).increment();

            if (result.status() == CloseResult.Status.NOT_DUE) {
                try {
                    publisher.publish(bizType, orderNo, result.remainingSeconds());
                } catch (RuntimeException e) {
                    log.warn("republish not-due order close failed, fallback job will close. orderNo={}",
                            orderNo, e);
                }
            }
            if (result.status() == CloseResult.Status.RETRY) {
                return ConsumeConcurrentlyStatus.RECONSUME_LATER;
            }
            return ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
        } catch (RuntimeException e) {
            meterRegistry.counter("order_close_messages_total",
                    "bizType", String.valueOf(bizType), "result", "ERROR").increment();
            log.error("order close message failed, retry later. bizType={}, orderNo={}",
                    bizType, orderNo, e);
            return ConsumeConcurrentlyStatus.RECONSUME_LATER;
        }
    }
}
