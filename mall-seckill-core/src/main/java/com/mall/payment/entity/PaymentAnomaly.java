package com.mall.payment.entity;

import java.math.BigDecimal;

/**
 * 对账异常：支付单已支付，但业务订单不是已支付状态。
 */
public record PaymentAnomaly(
        String payNo,
        int bizType,
        String orderNo,
        BigDecimal amount,
        String channelTxnNo,
        Integer orderStatus) {
}
