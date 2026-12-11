package com.mall.seckill.core.entity;

import java.time.LocalDateTime;

/**
 * attempt 抢占行：消费者建单写 ORDERED，恢复 Job 判失败写 FAILED，
 * attempt_id 唯一键负责仲裁，避免 DB 订单与 Redis 状态之间的 TOCTOU。
 */
public record SeckillAttempt(
        String attemptId,
        long activityId,
        long skuId,
        long userId,
        int status,
        String orderNo,
        LocalDateTime createdAt
) {
    public static final int STATUS_ORDERED = 1;
    public static final int STATUS_FAILED = 2;
}
