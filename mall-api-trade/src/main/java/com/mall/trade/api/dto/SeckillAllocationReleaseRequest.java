package com.mall.trade.api.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * commerce 内部接口：从秒杀库存回补普通库存请求。
 */
public record SeckillAllocationReleaseRequest(
        @NotNull(message = "skuId 不能为空") @Min(value = 1, message = "skuId 非法") Long skuId,
        @NotNull(message = "remaining 不能为空") @Min(value = 1, message = "remaining 必须大于 0")
        Integer remaining,
        @NotBlank(message = "bizNo 不能为空")
        @Size(max = 64, message = "bizNo 不能超过 64 个字符") String bizNo,
        @Size(max = 255, message = "invRemark 不能超过 255 个字符") String invRemark) {
}
