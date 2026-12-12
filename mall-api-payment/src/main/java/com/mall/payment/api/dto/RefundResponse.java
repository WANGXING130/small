package com.mall.payment.api.dto;

import java.math.BigDecimal;

public record RefundResponse(
        String refundNo,
        String payNo,
        String orderNo,
        BigDecimal amount,
        String status) {
}
