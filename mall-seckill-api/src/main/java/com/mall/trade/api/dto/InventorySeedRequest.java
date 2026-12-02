package com.mall.trade.api.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

public record InventorySeedRequest(
        @NotNull(message = "skuId 不能为空") Long skuId,
        @NotBlank(message = "商品名称不能为空") String name,
        @NotNull(message = "价格不能为空")
        @DecimalMin(value = "0.01", message = "价格必须大于 0") BigDecimal price,
        @NotNull(message = "库存不能为空")
        @Min(value = 0, message = "库存不能为负") Integer stock,
        /**
         * 显式重置已存在库存时必须为 true；首次初始化可省略。
         */
        Boolean allowReset) {
}
