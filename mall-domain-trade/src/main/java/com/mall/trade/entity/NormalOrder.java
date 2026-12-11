package com.mall.trade.entity;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record NormalOrder(
        long id,
        String orderNo,
        String clientRequestId,
        long userId,
        int source,
        BigDecimal totalAmount,
        BigDecimal payAmount,
        int status,
        LocalDateTime expireTime) {
}
