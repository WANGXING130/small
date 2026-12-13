package com.mall.trade.api.port;

/**
 * 秒杀库存回收时把剩余库存回补到普通库存的端口。
 * 实现在 trade 域内，负责 inv_stock、inv_stock_flow、stock_allocation 的写入。
 */
public interface InventoryAllocationPort {

    /**
     * @param activityId 活动 ID
     * @param skuId      SKU
     * @param remaining  需要回补的数量，必须 &gt; 0
     * @param bizNo      幂等业务号（如 RECYCLE:activityId:skuId）
     * @param invRemark  普通库存流水备注
     */
    void releaseFromSeckill(long activityId, long skuId, int remaining,
                            String bizNo, String invRemark);

    /**
     * 活动回收/取消后标记其划拨记录已回收，让普通库存重置检查不再依赖跨域查询。
     */
    void markAllocationRecycled(long activityId);
}
