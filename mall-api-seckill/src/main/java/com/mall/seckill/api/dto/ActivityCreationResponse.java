package com.mall.seckill.api.dto;

import java.time.LocalDateTime;

/**
 * 管理端活动创建状态视图。
 */
public record ActivityCreationResponse(
        long activityId,
        String requestId,
        String name,
        LocalDateTime startTime,
        LocalDateTime endTime,
        int status,
        int createStatus,
        String createStatusName,
        int allocated,
        String lastError,
        String failedStep,
        LocalDateTime failedAt,
        Long createdBy,
        Long lastOperator,
        String lastOperation,
        LocalDateTime lastOperationAt,
        LocalDateTime createdAt) {
}
