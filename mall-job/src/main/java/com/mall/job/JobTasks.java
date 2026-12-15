package com.mall.job;

import com.mall.close.outbox.CloseOutboxRelayService;
import com.mall.infra.properties.CloseProperties;
import com.mall.infra.properties.JobProperties;
import com.mall.infra.properties.PaymentProperties;
import com.mall.payment.entity.PaymentReconcileResult;
import com.mall.payment.service.PaymentOutboxRelayService;
import com.mall.payment.service.PaymentReconcileService;
import com.mall.seckill.core.entity.TradeReconcileResult;
import com.mall.seckill.core.properties.SeckillProperties;
import com.mall.seckill.core.service.job.SeckillAttemptCleanupService;
import com.mall.seckill.core.service.close.SeckillCancelService;
import com.mall.seckill.core.service.job.SeckillPendingRecoveryService;
import com.mall.seckill.core.service.refund.SeckillRefundStateService;
import com.mall.seckill.admin.SeckillActivityCreateMonitorService;
import com.mall.seckill.admin.SeckillStockRecycleService;
import com.mall.seckill.core.service.job.TradeReconcileService;
import com.mall.trade.service.NormalOrderTimeoutService;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.util.function.Supplier;

import lombok.RequiredArgsConstructor;
/**
 * Job 具体动作，供 Spring Scheduling 和 XXL-Job 两种调度方式复用。
 * 所有任务统一上报运行次数、耗时和业务事件指标。
 */
@Component
@RequiredArgsConstructor
public class JobTasks {

    private final SeckillCancelService cancelService;
    private final NormalOrderTimeoutService normalOrderTimeoutService;
    private final SeckillStockRecycleService stockRecycleService;
    private final SeckillPendingRecoveryService pendingRecoveryService;
    private final PaymentReconcileService paymentReconcileService;
    private final PaymentOutboxRelayService paymentOutboxRelayService;
    private final SeckillRefundStateService seckillRefundStateService;
    private final SeckillAttemptCleanupService attemptCleanupService;
    private final TradeReconcileService tradeReconcileService;
    private final CloseOutboxRelayService closeOutboxRelayService;
    private final SeckillActivityCreateMonitorService activityCreateMonitorService;
    private final SeckillProperties seckillProperties;
    private final PaymentProperties paymentProperties;
    private final JobProperties jobProperties;
    private final CloseProperties closeProperties;
    private final MeterRegistry meterRegistry;



    public int recoverPending() {
        return run("pending-recovery", () -> {
            int count = pendingRecoveryService.recover(seckillProperties.getPending().getBatch());
            count("pending_recovered", count);
            return count;
        });
    }

    public PaymentReconcileResult reconcilePayments() {
        return run("payment-reconcile", () -> {
            PaymentReconcileResult result = paymentReconcileService.reconcile(
                    paymentProperties.getReconcileBatch());
            int staleClosed = paymentReconcileService.closeStalePending(
                    paymentProperties.getReconcileBatch());
            count("payment_anomaly", result.anomalies());
            count("payment_fixed", result.fixed());
            count("payment_needs_refund", result.needsRefund());
            count("payment_stale_closed", staleClosed);
            return result;
        });
    }

    public int cleanupSeckillAttempts() {
        return run("seckill-attempt-cleanup", () -> {
            int count = attemptCleanupService.cleanup();
            count("seckill_attempt_cleaned", count);
            return count;
        });
    }

    public int processSeckillRefundStates() {
        return run("seckill-refund-state", () -> {
            int count = seckillRefundStateService.processPending(
                    paymentProperties.getRefundStateBatch());
            count("seckill_refund_state_success", count);
            return count;
        });
    }

    public int retryDeadSeckillRefundStates() {
        return run("seckill-refund-state-dead-retry", () -> {
            int count = seckillRefundStateService.retryDead(
                    paymentProperties.getRefundStateBatch());
            count("seckill_refund_state_dead_retry_success", count);
            return count;
        });
    }

    public TradeReconcileResult reconcileTrade() {
        return run("trade-reconcile", () -> {
            TradeReconcileResult result = tradeReconcileService.reconcile(
                    jobProperties.getTradeReconcileBatch());
            count("trade_anomaly", result.anomalies());
            return result;
        });
    }

    public int closeSeckillOrders() {
        return run("seckill-close", () -> {
            int count = cancelService.cancelExpired(jobProperties.getCloseBatch(),
                    closeProperties.getFallbackGraceSeconds());
            count("seckill_closed", count);
            return count;
        });
    }

    public int relayCloseOutbox() {
        return run("close-outbox-relay", () -> {
            int count = closeOutboxRelayService.relay(closeProperties.getOutboxBatch());
            count("close_outbox_relayed", count);
            return count;
        });
    }

    public int relayPaymentOutbox() {
        return run("payment-outbox-relay", () -> {
            int count = paymentOutboxRelayService.relay(paymentProperties.getOutboxBatch());
            count("payment_outbox_relayed", count);
            return count;
        });
    }

    public int closeNormalOrders() {
        return run("normal-close", () -> {
            int count = normalOrderTimeoutService.cancelExpired(
                    jobProperties.getNormalCloseBatch(),
                    closeProperties.getFallbackGraceSeconds());
            count("normal_closed", count);
            return count;
        });
    }

    public int recycleActivities() {
        return run("activity-recycle", () -> {
            int count = stockRecycleService.recycleEnded();
            count("activity_recycled", count);
            return count;
        });
    }

    public int markStuckActivityCreations() {
        return run("activity-create-stuck", () -> {
            int count = activityCreateMonitorService.markStuckCreations(
                    seckillProperties.getCreate().getStuckSeconds(),
                    seckillProperties.getCreate().getScanBatch());
            count("activity_create_stuck", count);
            return count;
        });
    }

    public SeckillActivityCreateMonitorService.ActivityCreateReconcileResult
            reconcileActivityCreations() {
        return run("activity-create-reconcile", () -> {
            SeckillActivityCreateMonitorService.ActivityCreateReconcileResult result =
                    activityCreateMonitorService.reconcile(
                            seckillProperties.getCreate().getScanBatch());
            count("activity_create_reconcile_anomaly", result.anomalies());
            return result;
        });
    }

    private <T> T run(String job, Supplier<T> supplier) {
        Timer.Sample sample = Timer.start(meterRegistry);
        try {
            T result = supplier.get();
            meterRegistry.counter("seckill_job_runs_total", "job", job, "result", "success")
                    .increment();
            return result;
        } catch (RuntimeException e) {
            meterRegistry.counter("seckill_job_runs_total", "job", job, "result", "error")
                    .increment();
            throw e;
        } finally {
            sample.stop(meterRegistry.timer("seckill_job_duration_seconds", "job", job));
        }
    }

    private void count(String event, long value) {
        if (value > 0) {
            meterRegistry.counter("seckill_job_events_total", "event", event).increment(value);
        }
    }
}
