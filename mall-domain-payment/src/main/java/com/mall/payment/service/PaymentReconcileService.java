package com.mall.payment.service;

import com.mall.payment.api.dto.PayableOrder;
import com.mall.payment.entity.PayOrder;
import com.mall.payment.entity.PaymentReconcileResult;
import com.mall.payment.repository.PayOrderRepository;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 支付对账：通过 {@link PaymentOrderGateway} 查询业务订单状态，不再直接 JOIN 订单表。
 * 只做安全自动修复（订单仍是待支付），其余仅告警。
 */
@Service
@RequiredArgsConstructor
public class PaymentReconcileService {

    private static final Logger log = LoggerFactory.getLogger(PaymentReconcileService.class);

    private final PayOrderRepository payOrderRepository;
    private final PaymentOrderGateway orderGateway;
    private final AtomicLong pendingCursor = new AtomicLong();
    private final AtomicLong paidCursor = new AtomicLong();

    /**
     * 关闭业务订单已取消/已过期但支付单仍为待支付的记录，避免“僵尸待支付单”。
     */
    public int closeStalePending(int limit) {
        int batchLimit = Math.max(1, limit);
        List<PayOrder> batch = payOrderRepository.findPendingAfter(pendingCursor.get(), batchLimit);
        advance(pendingCursor, batch, batchLimit);

        int closed = 0;
        LocalDateTime now = LocalDateTime.now();
        for (PayOrder pay : batch) {
            Optional<PayableOrder> order = orderGateway.find(pay.bizType(), pay.orderNo());
            boolean stale = order.isEmpty()
                    || order.get().status() != 0
                    || isExpired(order.get(), now);
            if (stale) {
                closed += payOrderRepository.markClosed(pay.payNo());
            }
        }
        if (closed > 0) {
            log.info("payment reconcile closed stale pending pays: {}", closed);
        }
        return closed;
    }

    public PaymentReconcileResult reconcile(int limit) {
        int batchLimit = Math.max(1, limit);
        List<PayOrder> batch = payOrderRepository.findPaidAfter(paidCursor.get(), batchLimit);
        advance(paidCursor, batch, batchLimit);

        int anomalies = 0;
        int fixed = 0;
        int needsRefund = 0;

        for (PayOrder pay : batch) {
            Optional<PayableOrder> found = orderGateway.find(pay.bizType(), pay.orderNo());
            if (found.isPresent() && found.get().status() == 1) {
                continue;
            }
            anomalies++;
            if (found.isPresent() && found.get().status() == 0
                    && orderGateway.markPaid(pay.bizType(), pay.orderNo())) {
                fixed++;
                log.warn("payment reconcile auto fixed: payNo={}, orderNo={}, bizType={}",
                        pay.payNo(), pay.orderNo(), pay.bizType());
            } else {
                needsRefund++;
                log.warn("payment reconcile needs manual handling: payNo={}, bizType={}, orderNo={}, "
                                + "amount={}, orderStatus={}",
                        pay.payNo(), pay.bizType(), pay.orderNo(), pay.amount(),
                        found.map(PayableOrder::status).orElse(null));
            }
        }

        PaymentReconcileResult result = new PaymentReconcileResult(anomalies, fixed, needsRefund);
        if (anomalies > 0) {
            log.warn("payment reconcile finished: anomalies={}, fixed={}, needsRefund={}",
                    result.anomalies(), result.fixed(), result.needsRefund());
        }
        return result;
    }

    private static boolean isExpired(PayableOrder order, LocalDateTime now) {
        return order.expireTime() != null && !order.expireTime().isAfter(now);
    }

    /**
     * 游标分页：当前批次不足 limit 说明已扫到末尾，下一轮从 0 重新开始。
     */
    private static void advance(AtomicLong cursor, List<PayOrder> batch, int limit) {
        if (batch.isEmpty() || batch.size() < limit) {
            cursor.set(0);
        } else {
            cursor.set(batch.get(batch.size() - 1).id());
        }
    }
}
