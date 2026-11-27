package com.mall.seckill.core.entity;

public record SeckillStock(
        long id,
        long activityId,
        long skuId,
        int stock,
        int sold) {
}
