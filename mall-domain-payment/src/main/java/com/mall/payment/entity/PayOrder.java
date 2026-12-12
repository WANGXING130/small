package com.mall.payment.entity;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 支付记录。status: 0 待支付、1 已支付、2 已关闭、3 失败、4 已退款。
 * 当前为同步 mock 支付：一业务订单一条支付记录。
 */
public record PayOrder(
        long id,
        String payNo,
        int bizType,
        String orderNo,
        long userId,
        BigDecimal amount,
        int status,
        LocalDateTime paidAt,
        LocalDateTime createdAt) {

    public boolean isPaid() {
        return status == 1;
    }
}
