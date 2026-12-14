package com.mall.trade.api.dto;

import java.util.List;

/**
 * 已成功划拨给某个秒杀活动的库存快照，用于超时后的状态查询与恢复。
 */
public record SeckillStockReservation(long activityId, List<SeckillStockReserveItem> items) {
}
