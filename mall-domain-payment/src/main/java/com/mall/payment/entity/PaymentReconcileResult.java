package com.mall.payment.entity;

/**
 * 支付对账结果：异常总数、自动修复数、需退款/人工处理数。
 */
public record PaymentReconcileResult(int anomalies, int fixed, int needsRefund) {
}
