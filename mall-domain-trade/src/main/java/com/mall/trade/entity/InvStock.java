package com.mall.trade.entity;

public record InvStock(long skuId, int availableStock, int lockedStock) {
}
