package com.mall.job;

import com.mall.payment.service.PaymentReconcileService;
import com.mall.seckill.core.properties.SeckillProperties;
import com.mall.seckill.core.service.SeckillCancelService;
import com.mall.seckill.core.service.SeckillPendingRecoveryService;
import com.mall.seckill.core.service.SeckillStockRecycleService;
import com.mall.trade.service.NormalOrderTimeoutService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 本地调度：秒杀超时关单、普通订单超时关单、活动结束库存回收。
 * 生产替换为 XXL-Job 分片任务。
 */
@Component
public class SeckillJobScheduler {

    private static final Logger log = LoggerFactory.getLogger(SeckillJobScheduler.class);

    private final SeckillCancelService cancelService;
    private final NormalOrderTimeoutService normalOrderTimeoutService;
    private final SeckillStockRecycleService stockRecycleService;
    private final SeckillPendingRecoveryService pendingRecoveryService;
    private final PaymentReconcileService paymentReconcileService;
    private final SeckillProperties properties;

    public SeckillJobScheduler(SeckillCancelService cancelService,
                               NormalOrderTimeoutService normalOrderTimeoutService,
                               SeckillStockRecycleService stockRecycleService,
                               SeckillPendingRecoveryService pendingRecoveryService,
                               PaymentReconcileService paymentReconcileService,
                               SeckillProperties properties) {
        this.cancelService = cancelService;
        this.normalOrderTimeoutService = normalOrderTimeoutService;
        this.stockRecycleService = stockRecycleService;
        this.pendingRecoveryService = pendingRecoveryService;
        this.paymentReconcileService = paymentReconcileService;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${seckill.pending.scan-interval-ms:30000}")
    public void recoverPendingReservations() {
        try {
            int count = pendingRecoveryService.recover(properties.getPending().getBatch());
            if (count > 0) {
                log.info("recover pending seckill reservations finished, handled={}", count);
            }
        } catch (Exception e) {
            log.error("recover pending seckill reservations job failed", e);
        }
    }

    @Scheduled(fixedDelayString = "${seckill.payment.reconcile-interval-ms:60000}")
    public void reconcilePayments() {
        try {
            int count = paymentReconcileService.reconcile(
                    properties.getPayment().getReconcileBatch());
            if (count > 0) {
                log.warn("payment reconcile finished, anomalies={}", count);
            }
        } catch (Exception e) {
            log.error("payment reconcile job failed", e);
        }
    }

    @Scheduled(fixedDelayString = "${seckill.job.close-interval-ms:30000}")
    public void closeExpiredSeckillOrders() {
        try {
            int count = cancelService.cancelExpired(properties.getJob().getCloseBatch());
            if (count > 0) {
                log.info("close expired seckill orders finished, cancelled={}", count);
            }
        } catch (Exception e) {
            log.error("close expired seckill orders job failed", e);
        }
    }

    @Scheduled(fixedDelayString = "${seckill.job.normal-close-interval-ms:30000}")
    public void closeExpiredNormalOrders() {
        try {
            int count = normalOrderTimeoutService.cancelExpired(
                    properties.getJob().getNormalCloseBatch());
            if (count > 0) {
                log.info("close expired normal orders finished, cancelled={}", count);
            }
        } catch (Exception e) {
            log.error("close expired normal orders job failed", e);
        }
    }

    @Scheduled(fixedDelayString = "${seckill.job.recycle-interval-ms:60000}")
    public void recycleEndedActivities() {
        try {
            int count = stockRecycleService.recycleEnded();
            if (count > 0) {
                log.info("recycle ended seckill activities finished, recycled={}", count);
            }
        } catch (Exception e) {
            log.error("recycle ended seckill activities job failed", e);
        }
    }
}
