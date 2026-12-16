package com.mall.trade.api.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 秒杀退款回补普通库存请求（commerce 内部接口）。
 */
public record SeckillRefundStockRequest(
        @NotBlank(message = "orderNo 不能为空")
        @Size(max = 32, message = "orderNo 不能超过 32 个字符") String orderNo,
        @Min(value = 1, message = "skuId 必须大于 0") long skuId,
        @Min(value = 1, message = "quantity 必须大于 0") int quantity) {
}
