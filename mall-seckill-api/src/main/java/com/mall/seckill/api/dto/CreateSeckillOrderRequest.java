package com.mall.seckill.api.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * 秒杀下单请求。每人每 SKU 限 1 件，quantity 仅允许 1。
 */
public record CreateSeckillOrderRequest(
        @NotNull(message = "activityId 不能为空") Long activityId,
        @NotNull(message = "skuId 不能为空") Long skuId,
        @Min(value = 1, message = "quantity 至少为 1") Integer quantity,
        @NotBlank(message = "token 不能为空") String token) {

    public int qty() {
        return quantity == null ? 1 : quantity;
    }
}
