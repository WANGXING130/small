package com.mall.trade.service;

import com.mall.trade.entity.NormalOrder;
import com.mall.trade.entity.NormalOrderItem;
import com.mall.trade.repository.NormalOrderRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 普通订单超时关单事务：状态 CAS + 库存回补 + 流水。
 */
@Service
public class NormalOrderCancelTxService {

    private final NormalOrderRepository orderRepository;
    private final InventoryStockService inventoryStockService;

    public NormalOrderCancelTxService(NormalOrderRepository orderRepository,
                                      InventoryStockService inventoryStockService) {
        this.orderRepository = orderRepository;
        this.inventoryStockService = inventoryStockService;
    }

    @Transactional
    public boolean cancel(NormalOrder order) {
        int rows = orderRepository.cancel(order.orderNo());
        if (rows == 0) {
            return false;
        }
        List<NormalOrderItem> items = orderRepository.findItems(order.orderNo());
        for (NormalOrderItem item : items) {
            inventoryStockService.restoreForOrder(item.skuId(), item.quantity(), order.orderNo());
        }
        return true;
    }
}
