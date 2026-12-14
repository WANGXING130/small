package com.mall.trade.api.dto;

import java.util.List;

/**
 * 秒杀活动创建时的批量划拨命令。
 *
 * <p>幂等键是 activityId：同一活动重复提交必须返回相同结果，不能重复扣减普通库存。
 * 实现方需要在一个本地事务内完成全部 SKU 的划拨，避免部分成功。</p>
 */
public record SeckillStockReserveCommand(long activityId, List<SeckillStockReserveItem> items) {
}
