package com.mall.seckill.core.entity;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record SeckillOrder(
        long id,
        String orderNo,
        String attemptId,
        long activityId,
        long skuId,
        long userId,
        int quantity,
        BigDecimal seckillPrice,
        BigDecimal payAmount,
        int status,
        LocalDateTime expireTime) {
}
