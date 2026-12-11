package com.mall.payment.api.dto;

import jakarta.validation.constraints.Size;

public record RefundRequest(
        @Size(max = 255, message = "退款原因不能超过 255 个字符") String reason) {
}
