package com.mall.payment.entity;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 支付单。status: 0 待支付、1 已支付、2 已关闭、3 失败。
 */
public record PayOrder(
        long id,
        String payNo,
        int bizType,
        String orderNo,
        long userId,
        BigDecimal amount,
        String channel,
        int status,
        String channelTxnNo,
        LocalDateTime paidAt,
        LocalDateTime createdAt) {

    public boolean isPaid() {
        return status == 1;
    }
}
