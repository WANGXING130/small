package com.mall.trade.api.dto;

/**
 * 一次秒杀库存划拨中的单个 SKU 明细。
 */
public record SeckillStockReserveItem(long skuId, int quantity) {
}
