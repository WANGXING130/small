package com.mall.payment.service;

/**
 * 退款本地事务提交后需要执行的补偿动作：
 * 回补普通库存、登记秒杀退款 Redis 终态修复任务。
 */
public record PaymentRefundCompensationEvent(
        String refundNo,
        String payNo,
        int bizType,
        String orderNo) {
}
