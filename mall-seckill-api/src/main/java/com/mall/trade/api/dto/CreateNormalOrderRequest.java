package com.mall.trade.api.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;

import java.util.List;

public record CreateNormalOrderRequest(
        @NotBlank(message = "clientRequestId 不能为空") String clientRequestId,
        @Valid @NotEmpty(message = "至少选择一个商品") List<NormalOrderItemRequest> items) {
}
