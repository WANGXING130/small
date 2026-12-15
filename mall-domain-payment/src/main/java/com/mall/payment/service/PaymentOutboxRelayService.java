package com.mall.payment.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall.infra.properties.PaymentProperties;
import com.mall.payment.entity.PaymentOutboxEvent;
import com.mall.payment.repository.PaymentOutboxEventRepository;
import com.mall.seckill.api.dto.SeckillOrderLine;
import com.mall.seckill.api.port.SeckillOrderQueryPort;
import com.mall.seckill.api.port.SeckillRefundStatePort;
import com.mall.trade.api.port.RefundStockPort;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 支付退款补偿 outbox relay：
 * - 在本地事务外执行库存回补与秒杀退款终态任务登记；
 * - 失败退避重试，超限进入死信；
 * - 补偿动作自身幂等（库存流水唯一键 / 退款任务按 refundNo 幂等）。
 */
@Service
@RequiredArgsConstructor
public class PaymentOutboxRelayService {

    private static final Logger log = LoggerFactory.getLogger(PaymentOutboxRelayService.class);

    private final PaymentOutboxEventRepository outboxRepository;
    private final ObjectMapper objectMapper;
    private final RefundStockPort refundStockPort;
    private final SeckillOrderQueryPort seckillOrderQueryPort;
    private final SeckillRefundStatePort seckillRefundStatePort;
    private final PaymentProperties properties;

    /**
     * Job 扫描待处理事件。
     */
    public int relay(int limit) {
        List<PaymentOutboxEvent> batch = outboxRepository.findPending(
                LocalDateTime.now(), Math.max(1, limit));
        int sent = 0;
        for (PaymentOutboxEvent event : batch) {
            if (process(event)) {
                sent++;
            }
        }
        return sent;
    }

    /**
     * 退款事务提交后立即 best-effort 处理一次；失败时事件保留 pending 由 Job 重试。
     */
    public boolean processEvent(String eventId) {
        if (eventId == null || eventId.isBlank()) {
            return false;
        }
        try {
            Optional<PaymentOutboxEvent> found = outboxRepository.findByEventId(eventId);
            if (found.isEmpty() || found.get().status() != 0) {
                return false;
            }
            return process(found.get());
        } catch (RuntimeException e) {
            log.error("payment outbox immediate dispatch failed, job will retry. eventId={}",
                    eventId, e);
            return false;
        }
    }

    private boolean process(PaymentOutboxEvent event) {
        try {
            PaymentRefundCompensationEvent payload = objectMapper.readValue(
                    event.payload(), PaymentRefundCompensationEvent.class);
            compensate(payload);
            outboxRepository.markSent(event.id());
            return true;
        } catch (Exception e) {
            int maxAttempts = Math.max(1, properties.getOutboxMaxAttempts());
            boolean dead = event.retryCount() + 1 >= maxAttempts;
            long backoff = Math.max(1, properties.getOutboxBackoffSeconds());
            try {
                outboxRepository.markRetry(event.id(),
                        LocalDateTime.now().plusSeconds(backoff),
                        e.getMessage(), maxAttempts);
            } catch (RuntimeException markError) {
                log.error("failed to mark payment outbox retry. eventId={}",
                        event.eventId(), markError);
            }
            if (dead) {
                log.error("payment outbox event dead. eventId={}, payload={}",
                        event.eventId(), event.payload(), e);
            } else {
                log.warn("payment outbox event failed, retry later. eventId={}, payload={}",
                        event.eventId(), event.payload(), e);
            }
            return false;
        }
    }

    private void compensate(PaymentRefundCompensationEvent payload) {
        if (payload.bizType() == PaymentOrderGateway.BIZ_SECKILL) {
            Optional<SeckillOrderLine> line = seckillOrderQueryPort.findLine(payload.orderNo());
            if (line.isPresent()) {
                refundStockPort.restoreSeckillLine(payload.orderNo(),
                        line.get().skuId(), line.get().quantity());
            } else {
                log.warn("refund stock restore skipped, seckill order missing. orderNo={}",
                        payload.orderNo());
            }
            seckillRefundStatePort.schedule(payload.refundNo(), payload.orderNo());
            return;
        }
        refundStockPort.restore(PaymentOrderGateway.BIZ_NORMAL, payload.orderNo());
    }
}
