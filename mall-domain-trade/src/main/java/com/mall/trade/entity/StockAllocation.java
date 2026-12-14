package com.mall.trade.entity;

/**
 * 普通库存与秒杀库存之间的划拨记录。
 *
 * <p>direction: 1 普通→秒杀；2 秒杀→普通。status: 1 成功。recycled: 1 已回收。</p>
 */
public record StockAllocation(
        long activityId,
        long skuId,
        int quantity,
        int direction,
        int status,
        int recycled) {
}
