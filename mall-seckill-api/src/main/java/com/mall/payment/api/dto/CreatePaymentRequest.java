package com.mall.payment.api.dto;

import jakarta.validation.constraints.NotBlank;

public record CreatePaymentRequest(
        @NotBlank(message = "orderNo 不能为空") String orderNo) {
}
