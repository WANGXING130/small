package com.mall.seckill.core.repository;

import com.mall.seckill.core.repository.mapper.StockFlowMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/**
 * 库存流水仓储：对外保留原 JdbcTemplate 仓储的 API，内部委托 MyBatis mapper。
 */
@Repository
@RequiredArgsConstructor
public class StockFlowRepository {

    private final StockFlowMapper mapper;

    /**
     * bizType: 1 扣减、2 回补、3 划拨入、4 划拨出、5 对账修复。
     */
    public void insert(long activityId, long skuId, String bizNo, int bizType,
                       int quantity, int beforeStock, int afterStock, String remark) {
        mapper.insert(activityId, skuId, bizNo, bizType, quantity, beforeStock, afterStock, remark);
    }
}
