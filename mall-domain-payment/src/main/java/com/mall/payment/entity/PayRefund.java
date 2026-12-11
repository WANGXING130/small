package com.mall.payment.entity;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 退款记录（同步 mock）。status: 1 成功、2 失败。
 */
public record PayRefund(
        long id,
        String refundNo,
        String payNo,
        int bizType,
        String orderNo,
        long userId,
        BigDecimal amount,
        String reason,
        int status,
        LocalDateTime createdAt) {
}
