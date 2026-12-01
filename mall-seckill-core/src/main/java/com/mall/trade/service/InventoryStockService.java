package com.mall.trade.service;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.trade.api.dto.InventorySeedRequest;
import com.mall.trade.entity.InvStock;
import com.mall.trade.repository.InvStockFlowRepository;
import com.mall.trade.repository.InvStockRepository;
import com.mall.trade.repository.ProductSkuRepository;
import com.mall.trade.repository.StockAllocationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Optional;

/**
 * 普通库存：种子、普通下单扣减/取消回补、向秒杀划拨。
 */
@Service
public class InventoryStockService {

    private final ProductSkuRepository productSkuRepository;
    private final InvStockRepository stockRepository;
    private final InvStockFlowRepository flowRepository;
    private final StockAllocationRepository allocationRepository;

    public InventoryStockService(ProductSkuRepository productSkuRepository,
                                 InvStockRepository stockRepository,
                                 InvStockFlowRepository flowRepository,
                                 StockAllocationRepository allocationRepository) {
        this.productSkuRepository = productSkuRepository;
        this.stockRepository = stockRepository;
        this.flowRepository = flowRepository;
        this.allocationRepository = allocationRepository;
    }

    @Transactional
    public InvStock seed(InventorySeedRequest request) {
        productSkuRepository.upsert(request.skuId(), request.name(), request.price());
        stockRepository.setStock(request.skuId(), request.stock());
        return stockRepository.find(request.skuId())
                .orElseThrow(() -> new IllegalStateException("inv stock missing after seed"));
    }

    @Transactional
    public void ensureStock(long skuId, String name, BigDecimal price, int stock) {
        productSkuRepository.upsert(skuId, name, price);
        stockRepository.ensureStock(skuId, stock);
    }

    /**
     * 活动创建时从普通库存划拨到秒杀库存，必须在活动创建事务内调用。
     */
    @Transactional
    public void reserveForSeckill(long activityId, long skuId, int quantity) {
        int rows = stockRepository.deduct(skuId, quantity);
        if (rows == 0) {
            throw new BizException(ErrorCode.STOCK_NOT_ENOUGH);
        }
        InvStock after = stockRepository.find(skuId)
                .orElseThrow(() -> new IllegalStateException("inv stock missing after allocation"));
        String bizNo = "ALLOC:" + activityId + ":" + skuId;
        flowRepository.insert(skuId, bizNo, 4, quantity,
                after.availableStock() + quantity, after.availableStock(), "划拨到秒杀库存");
        allocationRepository.insert(activityId, skuId, bizNo, 1, quantity);
    }

    /**
     * 普通下单扣减，必须在订单创建事务内调用。
     */
    @Transactional
    public void deductForOrder(long skuId, int quantity, String orderNo) {
        int rows = stockRepository.deduct(skuId, quantity);
        if (rows == 0) {
            throw new BizException(ErrorCode.STOCK_NOT_ENOUGH);
        }
        InvStock after = stockRepository.find(skuId)
                .orElseThrow(() -> new IllegalStateException("inv stock missing after deduct"));
        flowRepository.insert(skuId, "ORDER:" + orderNo + ":" + skuId, 1, quantity,
                after.availableStock() + quantity, after.availableStock(), "普通下单扣减");
    }

    /**
     * 订单取消回补，必须在取消事务内调用；订单状态 CAS 保证只执行一次。
     */
    @Transactional
    public void restoreForOrder(long skuId, int quantity, String orderNo) {
        int rows = stockRepository.restore(skuId, quantity);
        if (rows == 0) {
            throw new BizException(ErrorCode.SKU_NOT_FOUND);
        }
        InvStock after = stockRepository.find(skuId)
                .orElseThrow(() -> new IllegalStateException("inv stock missing after restore"));
        flowRepository.insert(skuId, "CANCEL:" + orderNo + ":" + skuId, 2, quantity,
                after.availableStock() - quantity, after.availableStock(), "订单取消回补");
    }

    public Optional<InvStock> findStock(long skuId) {
        return stockRepository.find(skuId);
    }
}
