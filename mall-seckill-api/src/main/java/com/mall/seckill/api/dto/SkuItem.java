package com.mall.seckill.api.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

public record SkuItem(
        @NotNull(message = "skuId 不能为空") Long skuId,
        @NotNull(message = "秒杀价不能为空")
        @DecimalMin(value = "0.01", message = "秒杀价必须大于 0") BigDecimal price,
        @NotNull(message = "库存不能为空")
        @Min(value = 1, message = "库存必须大于 0") Integer stock) {
}
