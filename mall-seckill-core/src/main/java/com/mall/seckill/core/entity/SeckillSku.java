package com.mall.seckill.core.entity;

import java.math.BigDecimal;

public record SeckillSku(
        long id,
        long activityId,
        long skuId,
        BigDecimal seckillPrice,
        int totalStock,
        int limitPerUser,
        int status) {
}
