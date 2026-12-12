package com.mall.trade.repository;

import com.mall.trade.repository.mapper.InvStockFlowMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/**
 * 普通库存流水仓储：保持仓储 API 不变，内部委托 MyBatis mapper。
 */
@Repository
@RequiredArgsConstructor
public class InvStockFlowRepository {

    private final InvStockFlowMapper mapper;

    /**
     * bizType: 1 下单扣减、2 取消回补、3 划拨入、4 划拨出。
     */
    public void insert(long skuId, String bizNo, int bizType, int quantity,
                       int beforeStock, int afterStock, String remark) {
        mapper.insert(skuId, bizNo, bizType, quantity, beforeStock, afterStock, remark);
    }
}
