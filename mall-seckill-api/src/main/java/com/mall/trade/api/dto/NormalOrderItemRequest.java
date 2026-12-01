package com.mall.trade.api.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record NormalOrderItemRequest(
        @NotNull(message = "skuId 不能为空") Long skuId,
        @NotNull(message = "quantity 不能为空")
        @Min(value = 1, message = "quantity 至少为 1") Integer quantity) {
}
