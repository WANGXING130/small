package com.mall.seckill.core.entity;

public record ExpiredOrder(
        String orderNo,
        String attemptId,
        long activityId,
        long skuId,
        long userId) {
}
