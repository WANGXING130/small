package com.mall.seckill.core.entity;

import java.time.LocalDateTime;

/**
 * 活动创建状态视图：用于人工处理列表、重试和中止。
 */
public record SeckillActivityCreation(
        long id,
        String name,
        String requestId,
        LocalDateTime startTime,
        LocalDateTime endTime,
        int status,
        int preheatStatus,
        int payTimeoutSeconds,
        boolean releaseQuotaOnCancel,
        int allocated,
        int createStatus,
        String lastError,
        LocalDateTime failedAt,
        String failedStep,
        Long createdBy,
        Long lastOperator,
        String lastOperation,
        LocalDateTime lastOperationAt,
        LocalDateTime createdAt) {
}
