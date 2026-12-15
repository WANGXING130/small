package com.mall.job;

import com.mall.payment.entity.PaymentReconcileResult;
import com.mall.seckill.core.entity.TradeReconcileResult;
import com.xxl.job.core.handler.annotation.XxlJob;
import com.xxl.job.core.context.XxlJobHelper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
/**
 * XXL-Job 执行器（seckill.job.mode=xxl）。
 * 任务名与 xxl-job-admin 中配置的 JobHandler 保持一致。
 */
@Component
@ConditionalOnProperty(prefix = "seckill.job", name = "mode", havingValue = "xxl")
@RequiredArgsConstructor
public class SeckillJobHandlers {

    private final JobTasks tasks;



    @XxlJob("seckillPendingRecovery")
    public void recoverPendingReservations() {
        int count = tasks.recoverPending();
        XxlJobHelper.log("pending recovered={}", count);
    }

    @XxlJob("orderCloseOutboxRelay")
    public void relayCloseOutbox() {
        int count = tasks.relayCloseOutbox();
        XxlJobHelper.log("order close outbox relayed={}", count);
    }

    @XxlJob("paymentRefundOutboxRelay")
    public void relayPaymentOutbox() {
        int count = tasks.relayPaymentOutbox();
        XxlJobHelper.log("payment outbox relayed={}", count);
    }

    @XxlJob("seckillAttemptCleanup")
    public void cleanupSeckillAttempts() {
        int count = tasks.cleanupSeckillAttempts();
        XxlJobHelper.log("seckill attempt cleanup deleted={}", count);
    }

    @XxlJob("seckillPaymentReconcile")
    public void reconcilePayments() {
        PaymentReconcileResult result = tasks.reconcilePayments();
        XxlJobHelper.log("payment reconcile anomalies={}, fixed={}, needsRefund={}",
                result.anomalies(), result.fixed(), result.needsRefund());
    }

    @XxlJob("seckillRefundState")
    public void processSeckillRefundStates() {
        int count = tasks.processSeckillRefundStates();
        XxlJobHelper.log("seckill refund state success={}", count);
    }

    @XxlJob("seckillRefundStateRetry")
    public void retryDeadSeckillRefundStates() {
        int count = tasks.retryDeadSeckillRefundStates();
        XxlJobHelper.log("dead seckill refund state retry success={}", count);
    }

    @XxlJob("seckillActivityCreateStuckScan")
    public void markStuckActivityCreations() {
        int count = tasks.markStuckActivityCreations();
        XxlJobHelper.log("stuck activity creations marked={}", count);
    }

    @XxlJob("seckillActivityCreateReconcile")
    public void reconcileActivityCreations() {
        var result = tasks.reconcileActivityCreations();
        XxlJobHelper.log("activity create reconcile checked={}, anomalies={}, details={}",
                result.checked(), result.anomalies(), result.details());
    }

    @XxlJob("seckillTradeReconcile")
    public void reconcileTradeState() {
        TradeReconcileResult result = tasks.reconcileTrade();
        XxlJobHelper.log("trade reconcile activities={}, anomalies={}",
                result.activities(), result.anomalies());
    }

    @XxlJob("seckillCloseOrders")
    public void closeExpiredSeckillOrders() {
        int count = tasks.closeSeckillOrders();
        XxlJobHelper.log("seckill orders cancelled={}", count);
    }

    @XxlJob("normalOrderClose")
    public void closeExpiredNormalOrders() {
        int count = tasks.closeNormalOrders();
        XxlJobHelper.log("normal orders cancelled={}", count);
    }

    @XxlJob("seckillActivityRecycle")
    public void recycleEndedActivities() {
        int count = tasks.recycleActivities();
        XxlJobHelper.log("activities recycled={}", count);
    }
}
