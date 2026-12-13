package com.mall.trade.repository;

import com.mall.trade.repository.mapper.StockAllocationMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/**
 * 库存划拨记录仓储：保持仓储 API 不变，内部委托 MyBatis mapper。
 */
@Repository
@RequiredArgsConstructor
public class StockAllocationRepository {

    private final StockAllocationMapper mapper;

    /**
     * direction: 1 普通→秒杀；2 秒杀→普通。
     */
    public void insert(long activityId, long skuId, String bizNo, int direction, int quantity) {
        mapper.insert(activityId, skuId, bizNo, direction, quantity);
    }

    /**
     * 该 SKU 是否仍被未回收的秒杀活动占用。
     */
    public boolean existsUnrecycledBySku(long skuId) {
        return mapper.countUnrecycledBySku(skuId) > 0;
    }

    /**
     * 活动回收/取消后标记其划拨记录，供后续库存重置检查使用。
     */
    public int markRecycledByActivity(long activityId) {
        return mapper.markRecycledByActivity(activityId);
    }
}
