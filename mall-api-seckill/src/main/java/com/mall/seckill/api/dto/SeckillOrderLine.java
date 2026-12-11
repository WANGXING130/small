package com.mall.seckill.api.dto;

/**
 * 秒杀订单的库存回补所需字段，供其他域通过端口读取，避免暴露 SeckillOrder 实体。
 */
public record SeckillOrderLine(long skuId, int quantity) {
}
