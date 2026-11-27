package com.mall.seckill.api.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDateTime;
import java.util.List;

public record ActivityCreateRequest(
        @NotBlank(message = "活动名称不能为空") String name,
        @NotNull(message = "开始时间不能为空") LocalDateTime startTime,
        @NotNull(message = "结束时间不能为空") LocalDateTime endTime,
        @Valid @NotEmpty(message = "至少配置一个 SKU") List<SkuItem> skus) {
}
