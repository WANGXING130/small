package com.mall.trade.api.dto;

public record InventoryStockResponse(Long skuId, Integer availableStock, Integer lockedStock) {
}
