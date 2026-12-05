package com.mall.seckill.core.entity;

import java.time.LocalDateTime;

/**
 * 秒杀退款 Redis 终态修复任务。
 * status: 0 待处理、1 成功、2 失败/死信。
 */
public record SeckillRefundTask(
        long id,
        String refundNo,
        String orderNo,
        String attemptId,
        long activityId,
        long skuId,
        long userId,
        int status,
        int attemptCount,
        LocalDateTime nextRetryAt,
        String lastError,
        LocalDateTime createdAt) {
}
