package com.mall.trade.api.dto;

import java.math.BigDecimal;

public record NormalOrderItemResponse(Long skuId, Integer quantity, BigDecimal unitPrice) {
}
