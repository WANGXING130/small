package com.mall.payment.service;

import com.mall.payment.entity.PaymentAnomaly;
import com.mall.payment.repository.PayOrderRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 支付对账：支付单已支付但业务订单未支付（含订单缺失）视为异常。
 * 只报告不自动改单，避免误把已退款/已取消订单改成已支付。
 */
@Service
public class PaymentReconcileService {

    private static final Logger log = LoggerFactory.getLogger(PaymentReconcileService.class);

    private final PayOrderRepository payOrderRepository;

    public PaymentReconcileService(PayOrderRepository payOrderRepository) {
        this.payOrderRepository = payOrderRepository;
    }

    public int reconcile(int limit) {
        List<PaymentAnomaly> anomalies = payOrderRepository.findPaidAnomalies(limit);
        for (PaymentAnomaly anomaly : anomalies) {
            log.warn("payment reconcile anomaly: payNo={}, bizType={}, orderNo={}, amount={}, "
                            + "channelTxnNo={}, orderStatus={}",
                    anomaly.payNo(), anomaly.bizType(), anomaly.orderNo(), anomaly.amount(),
                    anomaly.channelTxnNo(), anomaly.orderStatus());
        }
        if (!anomalies.isEmpty()) {
            log.warn("payment reconcile finished, anomalies={}", anomalies.size());
        }
        return anomalies.size();
    }
}
