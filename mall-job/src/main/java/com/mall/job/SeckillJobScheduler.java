package com.mall.job;

import com.mall.infra.properties.JobProperties;
import com.mall.payment.entity.PaymentReconcileResult;
import com.mall.seckill.core.entity.TradeReconcileResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
/**
 * 本地/单实例调度模式（seckill.job.mode=scheduling，默认）。
 * 生产使用 XXL-Job 时切到 mode=xxl，由 SeckillJobHandlers 接管。
 */
@Component
@ConditionalOnProperty(prefix = "seckill.job", name = "mode",
        havingValue = "scheduling", matchIfMissing = true)
@RequiredArgsConstructor
public class SeckillJobScheduler {

    private static final Logger log = LoggerFactory.getLogger(SeckillJobScheduler.class);

    private final JobTasks tasks;
    private final JobProperties jobProperties;

    @Scheduled(fixedDelayString = "${seckill.pending.scan-interval-ms:30000}")
    public void recoverPendingReservations() {
        if (!jobProperties.isSeckillEnabled()) {
            return;
        }
        try {
            int count = tasks.recoverPending();
            if (count > 0) {
                log.info("recover pending seckill reservations finished, handled={}", count);
            }
        } catch (Exception e) {
            log.error("recover pending seckill reservations job failed", e);
        }
    }

    @Scheduled(fixedDelayString = "${seckill.close.outbox-interval-ms:5000}")
    public void relayCloseOutbox() {
        if (!jobProperties.isNormalOrderEnabled()) {
            return;
        }
        try {
            int count = tasks.relayCloseOutbox();
            if (count > 0) {
                log.info("order close outbox relay finished, sent={}", count);
            }
        } catch (Exception e) {
            log.error("order close outbox relay job failed", e);
        }
    }

    @Scheduled(fixedDelayString = "${seckill.attempt.clean-interval-ms:3600000}")
    public void cleanupSeckillAttempts() {
        if (!jobProperties.isSeckillEnabled()) {
            return;
        }
        try {
            int count = tasks.cleanupSeckillAttempts();
            if (count > 0) {
                log.info("seckill attempt cleanup finished, deleted={}", count);
            }
        } catch (Exception e) {
            log.error("seckill attempt cleanup job failed", e);
        }
    }

    @Scheduled(fixedDelayString = "${seckill.payment.outbox-interval-ms:5000}")
    public void relayPaymentOutbox() {
        if (!jobProperties.isPaymentEnabled()) {
            return;
        }
        try {
            int count = tasks.relayPaymentOutbox();
            if (count > 0) {
                log.info("payment outbox relay finished, sent={}", count);
            }
        } catch (Exception e) {
            log.error("payment outbox relay job failed", e);
        }
    }

    @Scheduled(fixedDelayString = "${seckill.payment.reconcile-interval-ms:60000}")
    public void reconcilePayments() {
        if (!jobProperties.isPaymentEnabled()) {
            return;
        }
        try {
            PaymentReconcileResult result = tasks.reconcilePayments();
            if (result.anomalies() > 0) {
                log.warn("payment reconcile finished: anomalies={}, fixed={}, needsRefund={}",
                        result.anomalies(), result.fixed(), result.needsRefund());
            }
        } catch (Exception e) {
            log.error("payment reconcile job failed", e);
        }
    }

    @Scheduled(fixedDelayString = "${seckill.payment.refund-state-interval-ms:30000}")
    public void processSeckillRefundStates() {
        if (!jobProperties.isSeckillEnabled()) {
            return;
        }
        try {
            int count = tasks.processSeckillRefundStates();
            if (count > 0) {
                log.info("seckill refund state tasks finished, success={}", count);
            }
        } catch (Exception e) {
            log.error("seckill refund state job failed", e);
        }
    }

    @Scheduled(fixedDelayString = "${seckill.payment.refund-state-retry-interval-ms:300000}")
    public void retryDeadSeckillRefundStates() {
        if (!jobProperties.isSeckillEnabled()) {
            return;
        }
        try {
            int count = tasks.retryDeadSeckillRefundStates();
            if (count > 0) {
                log.info("dead seckill refund state retry finished, success={}", count);
            }
        } catch (Exception e) {
            log.error("dead seckill refund state retry job failed", e);
        }
    }

    @Scheduled(fixedDelayString = "${seckill.job.trade-reconcile-interval-ms:60000}")
    public void reconcileTradeState() {
        if (!jobProperties.isSeckillEnabled()) {
            return;
        }
        try {
            TradeReconcileResult result = tasks.reconcileTrade();
            if (result.anomalies() > 0) {
                log.warn("trade reconcile finished: activities={}, anomalies={}",
                        result.activities(), result.anomalies());
            }
        } catch (Exception e) {
            log.error("trade reconcile job failed", e);
        }
    }

    @Scheduled(fixedDelayString = "${seckill.job.close-interval-ms:30000}")
    public void closeExpiredSeckillOrders() {
        if (!jobProperties.isSeckillEnabled()) {
            return;
        }
        try {
            int count = tasks.closeSeckillOrders();
            if (count > 0) {
                log.info("close expired seckill orders finished, cancelled={}", count);
            }
        } catch (Exception e) {
            log.error("close expired seckill orders job failed", e);
        }
    }

    @Scheduled(fixedDelayString = "${seckill.job.normal-close-interval-ms:30000}")
    public void closeExpiredNormalOrders() {
        if (!jobProperties.isNormalOrderEnabled()) {
            return;
        }
        try {
            int count = tasks.closeNormalOrders();
            if (count > 0) {
                log.info("close expired normal orders finished, cancelled={}", count);
            }
        } catch (Exception e) {
            log.error("close expired normal orders job failed", e);
        }
    }

    @Scheduled(fixedDelayString = "${seckill.create.scan-interval-ms:60000}")
    public void markStuckActivityCreations() {
        if (!jobProperties.isSeckillEnabled()) {
            return;
        }
        try {
            int count = tasks.markStuckActivityCreations();
            if (count > 0) {
                log.warn("stuck activity creations marked MANUAL_REVIEW, count={}", count);
            }
        } catch (Exception e) {
            log.error("mark stuck activity creations job failed", e);
        }
    }

    @Scheduled(fixedDelayString = "${seckill.create.reconcile-interval-ms:300000}")
    public void reconcileActivityCreations() {
        if (!jobProperties.isSeckillEnabled()) {
            return;
        }
        try {
            var result = tasks.reconcileActivityCreations();
            if (result.anomalies() > 0) {
                log.warn("activity create reconcile anomalies={}, details={}",
                        result.anomalies(), result.details());
            }
        } catch (Exception e) {
            log.error("activity create reconcile job failed", e);
        }
    }

    @Scheduled(fixedDelayString = "${seckill.job.recycle-interval-ms:60000}")
    public void recycleEndedActivities() {
        if (!jobProperties.isSeckillEnabled()) {
            return;
        }
        try {
            int count = tasks.recycleActivities();
            if (count > 0) {
                log.info("recycle ended seckill activities finished, recycled={}", count);
            }
        } catch (Exception e) {
            log.error("recycle ended seckill activities job failed", e);
        }
    }
}
