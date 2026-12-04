package com.mall.payment.api.dto;

import java.math.BigDecimal;

public record PaymentResponse(
        String payNo,
        String orderNo,
        int bizType,
        BigDecimal amount,
        String status) {
}
