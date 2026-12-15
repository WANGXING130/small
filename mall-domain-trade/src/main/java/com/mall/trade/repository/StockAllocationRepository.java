package com.mall.trade.repository;

import com.mall.trade.entity.StockAllocation;
import com.mall.trade.entity.StockAllocationByBizNo;
import com.mall.trade.repository.mapper.StockAllocationMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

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
     * 按 biz_no 幂等占位；返回 0 表示已存在（不抛重复键异常）。
     */
    public int insertIfAbsent(long activityId, long skuId, String bizNo,
                              int direction, int quantity) {
        return mapper.insertIfAbsent(activityId, skuId, bizNo, direction, quantity);
    }

    public Optional<StockAllocationByBizNo> findByBizNo(String bizNo) {
        return Optional.ofNullable(mapper.findByBizNo(bizNo));
    }

    /**
     * 查询某活动指定方向的全部划拨记录，供幂等重放比对和恢复使用。
     */
    public List<StockAllocation> findByActivityIdAndDirection(long activityId, int direction) {
        return mapper.findByActivityIdAndDirection(activityId, direction);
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
