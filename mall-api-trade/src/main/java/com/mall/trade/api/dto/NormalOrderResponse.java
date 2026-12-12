package com.mall.trade.api.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public record NormalOrderResponse(
        String orderNo,
        String status,
        BigDecimal totalAmount,
        BigDecimal payAmount,
        LocalDateTime expireTime,
        List<NormalOrderItemResponse> items) {
}
