package com.mall.trade.service;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.trade.api.port.InventoryAllocationPort;
import com.mall.trade.entity.InvStock;
import com.mall.trade.repository.InvStockFlowRepository;
import com.mall.trade.repository.InvStockRepository;
import com.mall.trade.repository.StockAllocationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 普通库存侧的秒杀划拨回补实现。
 */
@Service
public class InventoryAllocationService implements InventoryAllocationPort {

    private final InvStockRepository stockRepository;
    private final InvStockFlowRepository flowRepository;
    private final StockAllocationRepository allocationRepository;

    public InventoryAllocationService(InvStockRepository stockRepository,
                                      InvStockFlowRepository flowRepository,
                                      StockAllocationRepository allocationRepository) {
        this.stockRepository = stockRepository;
        this.flowRepository = flowRepository;
        this.allocationRepository = allocationRepository;
    }

    @Override
    @Transactional
    public void releaseFromSeckill(long activityId, long skuId, int remaining,
                                   String bizNo, String invRemark) {
        int restored = stockRepository.restore(skuId, remaining);
        if (restored == 0) {
            throw new BizException(ErrorCode.SKU_NOT_FOUND, "普通库存不存在: " + skuId);
        }
        InvStock invStock = stockRepository.find(skuId)
                .orElseThrow(() -> new IllegalStateException(
                        "inv stock missing after recycle: " + skuId));

        flowRepository.insert(skuId, bizNo, 3, remaining,
                invStock.availableStock() - remaining, invStock.availableStock(), invRemark);
        allocationRepository.insert(activityId, skuId, bizNo, 2, remaining);
    }
}
