package com.mall.seckill.api.dto;

import jakarta.validation.constraints.NotNull;

public record TokenRequest(
        @NotNull(message = "activityId 不能为空") Long activityId,
        @NotNull(message = "skuId 不能为空") Long skuId) {
}
