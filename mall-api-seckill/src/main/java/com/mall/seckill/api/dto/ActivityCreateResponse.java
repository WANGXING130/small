package com.mall.seckill.api.dto;

/**
 * 活动创建响应：正常为 ACTIVE；失败后活动已落库时返回 MANUAL_REVIEW，
 * 管理端按 activityId 或 requestId 进行重试/中止。
 */
public record ActivityCreateResponse(
        Long activityId,
        String createStatus,
        String lastError,
        Integer activityStatus) {

    public ActivityCreateResponse(Long activityId) {
        this(activityId, "ACTIVE", null, null);
    }

    public ActivityCreateResponse(Long activityId, String createStatus, String lastError) {
        this(activityId, createStatus, lastError, null);
    }
}
