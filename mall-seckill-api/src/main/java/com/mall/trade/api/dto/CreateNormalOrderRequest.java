package com.mall.trade.api.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;

public record CreateNormalOrderRequest(
        @NotBlank(message = "clientRequestId 不能为空")
        @Size(max = 64, message = "clientRequestId 不能超过 64 个字符") String clientRequestId,
        @Valid @NotEmpty(message = "至少选择一个商品")
        @Size(max = 100, message = "单次最多 100 个 SKU") List<NormalOrderItemRequest> items) {
}
