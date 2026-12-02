package com.mall.trade.service;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.trade.api.dto.InventorySeedRequest;
import com.mall.trade.entity.InvStock;
import com.mall.trade.repository.InvStockFlowRepository;
import com.mall.trade.repository.InvStockRepository;
import com.mall.trade.repository.NormalOrderRepository;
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
    private final NormalOrderRepository normalOrderRepository;

    public InventoryStockService(ProductSkuRepository productSkuRepository,
                                 InvStockRepository stockRepository,
                                 InvStockFlowRepository flowRepository,
                                 StockAllocationRepository allocationRepository,
                                 NormalOrderRepository normalOrderRepository) {
        this.productSkuRepository = productSkuRepository;
        this.stockRepository = stockRepository;
        this.flowRepository = flowRepository;
        this.allocationRepository = allocationRepository;
        this.normalOrderRepository = normalOrderRepository;
    }

    /**
     * 初始化/显式重置库存。已存在的库存必须在有在途业务时拒绝重置：
     * - 待支付普通订单；
     * - 仍被未回收秒杀活动占用的划拨库存。
     */
    @Transactional
    public InvStock seed(InventorySeedRequest request) {
        // 先锁库存行：拿到锁后再检查在途业务，检查与重置之间不会被并发扣减/划拨插入。
        Optional<InvStock> existing = stockRepository.findForUpdate(request.skuId());
        if (existing.isPresent()) {
            if (!Boolean.TRUE.equals(request.allowReset())) {
                throw new BizException(ErrorCode.PARAM_ERROR,
                        "库存已存在；如确需重置请传 allowReset=true");
            }
            if (normalOrderRepository.existsActiveBySku(request.skuId())) {
                throw new BizException(ErrorCode.ORDER_STATUS_ILLEGAL,
                        "存在待支付订单，禁止重置库存");
            }
            if (allocationRepository.existsUnrecycledBySku(request.skuId())) {
                throw new BizException(ErrorCode.ORDER_STATUS_ILLEGAL,
                        "库存已划拨给未回收的秒杀活动，禁止重置");
            }
        }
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
