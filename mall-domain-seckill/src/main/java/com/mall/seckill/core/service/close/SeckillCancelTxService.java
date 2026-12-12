package com.mall.seckill.core.service.close;

import com.mall.seckill.core.entity.ExpiredOrder;
import com.mall.seckill.core.entity.SeckillStock;
import com.mall.seckill.core.repository.SeckillOrderRepository;
import com.mall.seckill.core.repository.SeckillStockRepository;
import com.mall.seckill.core.repository.StockFlowRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 超时关单事务：状态 CAS + DB 库存回补 + 流水。
 */
@Service
public class SeckillCancelTxService {

    private final SeckillOrderRepository orderRepository;
    private final SeckillStockRepository stockRepository;
    private final StockFlowRepository flowRepository;

    public SeckillCancelTxService(SeckillOrderRepository orderRepository,
                                  SeckillStockRepository stockRepository,
                                  StockFlowRepository flowRepository) {
        this.orderRepository = orderRepository;
        this.stockRepository = stockRepository;
        this.flowRepository = flowRepository;
    }

    @Transactional
    public boolean cancel(ExpiredOrder order) {
        int rows = orderRepository.cancel(order.orderNo(), "TIMEOUT");
        if (rows == 0) {
            return false;
        }
        int restored = stockRepository.restore(order.activityId(), order.skuId(), 1);
        if (restored == 0) {
            throw new IllegalStateException("stock row missing while cancelling order " + order.orderNo());
        }
        SeckillStock stockAfter = stockRepository.find(order.activityId(), order.skuId())
                .orElseThrow(() -> new IllegalStateException("stock row missing after restore"));
        flowRepository.insert(order.activityId(), order.skuId(), order.orderNo(), 2, 1,
                stockAfter.stock() - 1, stockAfter.stock(), "超时关单回补");
        return true;
    }
}
