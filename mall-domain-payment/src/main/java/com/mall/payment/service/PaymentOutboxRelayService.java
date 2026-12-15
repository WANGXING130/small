package com.mall.payment.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall.infra.properties.PaymentProperties;
import com.mall.payment.entity.PaymentOutboxEvent;
import com.mall.payment.repository.PaymentOutboxEventRepository;
import com.mall.seckill.api.dto.SeckillOrderLine;
import com.mall.seckill.api.port.SeckillOrderQueryPort;
import com.mall.seckill.api.port.SeckillRefundStatePort;
import com.mall.trade.api.port.RefundStockPort;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 支付退款补偿 outbox relay：
 * - 本地事务外执行库存回补与秒杀退款终态任务登记；
 * - 基于 claimed_by/claimed_at 租约 claim，多实例或重入时同一事件只由一个 worker 处理；
 * - 失败退避重试，超限进入死信；补偿动作自身幂等（库存流水唯一键 / 退款任务按 refundNo 幂等）。
 */
@Service
public class PaymentOutboxRelayService {

    private static final Logger log = LoggerFactory.getLogger(PaymentOutboxRelayService.class);

    private final PaymentOutboxEventRepository outboxRepository;
    private final ObjectMapper objectMapper;
    private final RefundStockPort refundStockPort;
    private final SeckillOrderQueryPort seckillOrderQueryPort;
    private final SeckillRefundStatePort seckillRefundStatePort;
    private final PaymentProperties properties;
    private final MeterRegistry meterRegistry;
    private final String workerId = UUID.randomUUID().toString();
    private final AtomicLong pendingGauge = new AtomicLong();
    private final AtomicLong deadGauge = new AtomicLong();
    private final AtomicLong lastRunGauge = new AtomicLong();

    public PaymentOutboxRelayService(PaymentOutboxEventRepository outboxRepository,
                                     ObjectMapper objectMapper,
                                     RefundStockPort refundStockPort,
                                     SeckillOrderQueryPort seckillOrderQueryPort,
                                     SeckillRefundStatePort seckillRefundStatePort,
                                     PaymentProperties properties,
                                     MeterRegistry meterRegistry) {
        this.outboxRepository = outboxRepository;
        this.objectMapper = objectMapper;
        this.refundStockPort = refundStockPort;
        this.seckillOrderQueryPort = seckillOrderQueryPort;
        this.seckillRefundStatePort = seckillRefundStatePort;
        this.properties = properties;
        this.meterRegistry = meterRegistry;
        meterRegistry.gauge("payment_outbox_pending", pendingGauge, AtomicLong::get);
        meterRegistry.gauge("payment_outbox_dead", deadGauge, AtomicLong::get);
        meterRegistry.gauge("payment_outbox_relay_last_run_timestamp_seconds", lastRunGauge,
                AtomicLong::get);
    }

    /**
     * Job 扫描待处理事件。
     */
    public int relay(int limit) {
        int sent = 0;
        try {
            long leaseSeconds = Math.max(1, properties.getOutboxLeaseSeconds());
            LocalDateTime scanNow = LocalDateTime.now();
            List<PaymentOutboxEvent> batch = outboxRepository.findPending(
                    scanNow, scanNow.minusSeconds(leaseSeconds), Math.max(1, limit));
            for (PaymentOutboxEvent event : batch) {
                // 每条事件重新取时间，避免长批次处理时间超过租约后刚 claim 就被其他实例视为过期
                LocalDateTime claimNow = LocalDateTime.now();
                LocalDateTime staleBefore = claimNow.minusSeconds(leaseSeconds);
                if (outboxRepository.claim(event.id(), workerId, claimNow, staleBefore) != 1) {
                    continue;
                }
                if (process(event)) {
                    sent++;
                }
            }
        } finally {
            lastRunGauge.set(System.currentTimeMillis() / 1000L);
            refreshGauges();
        }
        return sent;
    }

    private boolean process(PaymentOutboxEvent event) {
        try {
            PaymentRefundCompensationEvent payload = objectMapper.readValue(
                    event.payload(), PaymentRefundCompensationEvent.class);
            compensate(payload);
            outboxRepository.markSent(event.id());
            meterRegistry.counter("payment_outbox_relayed_total").increment();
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
                meterRegistry.counter("payment_outbox_dead_total").increment();
                log.error("payment outbox event dead. eventId={}, payload={}",
                        event.eventId(), event.payload(), e);
            } else {
                meterRegistry.counter("payment_outbox_retry_total").increment();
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

    private void refreshGauges() {
        try {
            pendingGauge.set(outboxRepository.countByStatus(0));
            deadGauge.set(outboxRepository.countByStatus(2));
        } catch (RuntimeException e) {
            log.warn("failed to refresh payment outbox gauges", e);
        }
    }
}
