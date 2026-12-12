package com.mall.infra.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 支付/退款/对账配置。
 */
@ConfigurationProperties(prefix = "seckill.payment")
public class PaymentProperties {

    private long reconcileIntervalMs = 60000;
    private int reconcileBatch = 200;
    private long refundStateIntervalMs = 30000;
    private int refundStateBatch = 100;
    private int refundStateMaxAttempts = 5;
    private long refundStateBackoffSeconds = 30;

    public long getReconcileIntervalMs() {
        return reconcileIntervalMs;
    }

    public void setReconcileIntervalMs(long reconcileIntervalMs) {
        this.reconcileIntervalMs = reconcileIntervalMs;
    }

    public int getReconcileBatch() {
        return reconcileBatch;
    }

    public void setReconcileBatch(int reconcileBatch) {
        this.reconcileBatch = reconcileBatch;
    }

    public long getRefundStateIntervalMs() {
        return refundStateIntervalMs;
    }

    public void setRefundStateIntervalMs(long refundStateIntervalMs) {
        this.refundStateIntervalMs = refundStateIntervalMs;
    }

    public int getRefundStateBatch() {
        return refundStateBatch;
    }

    public void setRefundStateBatch(int refundStateBatch) {
        this.refundStateBatch = refundStateBatch;
    }

    public int getRefundStateMaxAttempts() {
        return refundStateMaxAttempts;
    }

    public void setRefundStateMaxAttempts(int refundStateMaxAttempts) {
        this.refundStateMaxAttempts = refundStateMaxAttempts;
    }

    public long getRefundStateBackoffSeconds() {
        return refundStateBackoffSeconds;
    }

    public void setRefundStateBackoffSeconds(long refundStateBackoffSeconds) {
        this.refundStateBackoffSeconds = refundStateBackoffSeconds;
    }
}
