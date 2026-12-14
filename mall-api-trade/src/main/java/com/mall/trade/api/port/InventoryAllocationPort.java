package com.mall.trade.api.port;

import com.mall.trade.api.dto.SeckillStockReservation;
import com.mall.trade.api.dto.SeckillStockReserveCommand;

import java.util.Optional;

/**
 * 秒杀与普通库存之间的划拨端口。
 * 实现在 trade 域内，负责 inv_stock、inv_stock_flow、stock_allocation 的写入。
 */
public interface InventoryAllocationPort {

    /**
     * 活动创建时批量划拨普通库存到秒杀库存。
     *
     * <p>必须在一个 trade 本地事务内完成：任一 SKU 失败则全部回滚。
     * 同一 activityId 重复调用必须幂等，不能重复扣减；请求内容不一致时抛
     * {@code IDEMPOTENCY_CONFLICT}。</p>
     */
    void reserveForSeckill(SeckillStockReserveCommand command);

    /**
     * 查询某活动当前未回收的划拨明细，供创建超时后的恢复/对账使用。
     */
    Optional<SeckillStockReservation> findSeckillReservation(long activityId);

    /**
     * 中止某活动的划拨：幂等释放全部未回收划拨，并写入中止墓碑，
     * 之后同一 activityId 的 reserve 会被拒绝，避免 late reserve 形成孤儿库存。
     */
    void abortSeckillReservation(long activityId);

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
