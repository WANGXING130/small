package com.mall.payment.service;

import com.mall.payment.entity.PaymentAnomaly;
import com.mall.payment.entity.PaymentReconcileResult;
import com.mall.payment.repository.PayOrderRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 支付对账：支付记录已支付但业务订单未支付。
 * 只做安全自动修复（订单仍是待支付），其余仅告警。
 */
@Service
public class PaymentReconcileService {

    private static final Logger log = LoggerFactory.getLogger(PaymentReconcileService.class);

    private final PayOrderRepository payOrderRepository;
    private final PaymentOrderGateway orderGateway;

    public PaymentReconcileService(PayOrderRepository payOrderRepository,
                                   PaymentOrderGateway orderGateway) {
        this.payOrderRepository = payOrderRepository;
        this.orderGateway = orderGateway;
    }

    /**
     * 关闭业务订单已取消/已过期但支付单仍为待支付的记录，避免“僵尸待支付单”。
     */
    public int closeStalePending(int limit) {
        int closed = payOrderRepository.closeStalePending(limit);
        if (closed > 0) {
            log.info("payment reconcile closed stale pending pays: {}", closed);
        }
        return closed;
    }

    public PaymentReconcileResult reconcile(int limit) {
        List<PaymentAnomaly> anomalies = payOrderRepository.findPaidAnomalies(limit);
        int fixed = 0;
        int needsRefund = 0;

        for (PaymentAnomaly anomaly : anomalies) {
            Integer orderStatus = anomaly.orderStatus();
            if (orderStatus != null && orderStatus == 0) {
                if (orderGateway.markPaid(anomaly.bizType(), anomaly.orderNo())) {
                    fixed++;
                    log.warn("payment reconcile auto fixed: payNo={}, orderNo={}, bizType={}",
                            anomaly.payNo(), anomaly.orderNo(), anomaly.bizType());
                } else {
                    needsRefund++;
                    log.warn("payment reconcile fix failed, needs manual check: payNo={}, orderNo={}, bizType={}",
                            anomaly.payNo(), anomaly.orderNo(), anomaly.bizType());
                }
                continue;
            }
            needsRefund++;
            log.warn("payment reconcile needs manual handling: payNo={}, bizType={}, orderNo={}, "
                            + "amount={}, orderStatus={}",
                    anomaly.payNo(), anomaly.bizType(), anomaly.orderNo(), anomaly.amount(), orderStatus);
        }

        PaymentReconcileResult result = new PaymentReconcileResult(anomalies.size(), fixed, needsRefund);
        if (!anomalies.isEmpty()) {
            log.warn("payment reconcile finished: anomalies={}, fixed={}, needsRefund={}",
                    result.anomalies(), result.fixed(), result.needsRefund());
        }
        return result;
    }
}
