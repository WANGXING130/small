package com.mall.seckill.core.service;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.seckill.core.entity.SeckillSku;
import com.mall.seckill.core.entity.SeckillStock;
import com.mall.seckill.core.repository.SeckillActivityRepository;
import com.mall.seckill.core.repository.SeckillSkuRepository;
import com.mall.seckill.core.repository.SeckillStockRepository;
import com.mall.seckill.core.repository.StockFlowRepository;
import com.mall.trade.entity.InvStock;
import com.mall.trade.repository.InvStockFlowRepository;
import com.mall.trade.repository.InvStockRepository;
import com.mall.trade.repository.StockAllocationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * 活动结束库存回收：锁定秒杀库存行，剩余库存回补普通库存。
 *
 * 回收延迟由 Job 的 graceSeconds 控制，需覆盖普通订单支付超时，避免未支付订单后续取消再回补秒杀库存。
 */
@Service
public class SeckillStockRecycleTxService {

    private final SeckillActivityRepository activityRepository;
    private final SeckillSkuRepository skuRepository;
    private final SeckillStockRepository stockRepository;
    private final StockFlowRepository stockFlowRepository;
    private final StockAllocationRepository allocationRepository;
    private final InvStockRepository invStockRepository;
    private final InvStockFlowRepository invStockFlowRepository;

    public SeckillStockRecycleTxService(SeckillActivityRepository activityRepository,
                                        SeckillSkuRepository skuRepository,
                                        SeckillStockRepository stockRepository,
                                        StockFlowRepository stockFlowRepository,
                                        StockAllocationRepository allocationRepository,
                                        InvStockRepository invStockRepository,
                                        InvStockFlowRepository invStockFlowRepository) {
        this.activityRepository = activityRepository;
        this.skuRepository = skuRepository;
        this.stockRepository = stockRepository;
        this.stockFlowRepository = stockFlowRepository;
        this.allocationRepository = allocationRepository;
        this.invStockRepository = invStockRepository;
        this.invStockFlowRepository = invStockFlowRepository;
    }

    /**
     * @return 该活动下需要清理 Redis key 的 skuId；空表示已被其他实例回收
     */
    @Transactional
    public List<Long> recycle(long activityId) {
        int rows = activityRepository.markRecycled(activityId);
        if (rows == 0) {
            return List.of();
        }

        List<SeckillSku> skus = skuRepository.findByActivityId(activityId);
        List<Long> skuIds = new ArrayList<>();
        for (SeckillSku sku : skus) {
            skuIds.add(sku.skuId());
            SeckillStock stock = stockRepository.findForUpdate(activityId, sku.skuId())
                    .orElseThrow(() -> new IllegalStateException(
                            "seckill stock missing during recycle: " + sku.skuId()));
            int remaining = stock.stock();
            if (remaining <= 0) {
                continue;
            }

            String bizNo = "RECYCLE:" + activityId + ":" + sku.skuId();
            int restored = invStockRepository.restore(sku.skuId(), remaining);
            if (restored == 0) {
                throw new BizException(ErrorCode.SKU_NOT_FOUND, "普通库存不存在: " + sku.skuId());
            }
            InvStock invStock = invStockRepository.find(sku.skuId())
                    .orElseThrow(() -> new IllegalStateException(
                            "inv stock missing after recycle: " + sku.skuId()));

            invStockFlowRepository.insert(sku.skuId(), bizNo, 3, remaining,
                    invStock.availableStock() - remaining, invStock.availableStock(), "秒杀库存回收");
            allocationRepository.insert(activityId, sku.skuId(), bizNo, 2, remaining);
            stockRepository.clearStock(activityId, sku.skuId());
            stockFlowRepository.insert(activityId, sku.skuId(), bizNo, 4, remaining,
                    remaining, 0, "活动结束库存回收");
        }
        return skuIds;
    }
}
