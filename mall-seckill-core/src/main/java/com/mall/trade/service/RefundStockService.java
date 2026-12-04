package com.mall.trade.service;

import com.mall.seckill.core.entity.SeckillOrder;
import com.mall.seckill.core.repository.SeckillOrderRepository;
import com.mall.trade.entity.InvStock;
import com.mall.trade.entity.NormalOrderItem;
import com.mall.trade.repository.InvStockFlowRepository;
import com.mall.trade.repository.InvStockRepository;
import com.mall.trade.repository.NormalOrderRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;

/**
 * 退款库存回补：已支付退款只回补普通库存 inv_stock，不把已售商品放回秒杀池，
 * 也不恢复秒杀购买资格。库存流水唯一键作为重复回补的幂等闸门。
 */
@Service
public class RefundStockService {

    private static final Logger log = LoggerFactory.getLogger(RefundStockService.class);

    public static final int BIZ_NORMAL = 1;
    public static final int BIZ_SECKILL = 2;
    private static final int FLOW_RESTORE = 2;

    private final NormalOrderRepository normalOrderRepository;
    private final SeckillOrderRepository seckillOrderRepository;
    private final InvStockRepository stockRepository;
    private final InvStockFlowRepository flowRepository;

    public RefundStockService(NormalOrderRepository normalOrderRepository,
                              SeckillOrderRepository seckillOrderRepository,
                              InvStockRepository stockRepository,
                              InvStockFlowRepository flowRepository) {
        this.normalOrderRepository = normalOrderRepository;
        this.seckillOrderRepository = seckillOrderRepository;
        this.stockRepository = stockRepository;
        this.flowRepository = flowRepository;
    }

    /**
     * 必须在退款本地事务内调用；订单状态 CAS 1→3 成功后才回补，保证每笔订单最多一次。
     */
    @Transactional
    public void restore(int bizType, String orderNo) {
        if (bizType == BIZ_SECKILL) {
            restoreSeckill(orderNo);
            return;
        }
        restoreNormal(orderNo);
    }

    private void restoreNormal(String orderNo) {
        List<NormalOrderItem> items = normalOrderRepository.findItems(orderNo);
        if (items.isEmpty()) {
            log.warn("refund stock restore skipped, normal order items missing. orderNo={}", orderNo);
            return;
        }
        // 与下单/取消一致，按 skuId 升序回补，避免多 SKU 交叉死锁
        for (NormalOrderItem item : items.stream()
                .sorted(Comparator.comparingLong(NormalOrderItem::skuId))
                .toList()) {
            restoreSku(item.skuId(), item.quantity(), orderNo);
        }
    }

    private void restoreSeckill(String orderNo) {
        SeckillOrder order = seckillOrderRepository.findByOrderNo(orderNo).orElse(null);
        if (order == null) {
            log.warn("refund stock restore skipped, seckill order missing. orderNo={}", orderNo);
            return;
        }
        restoreSku(order.skuId(), order.quantity(), orderNo);
    }

    private void restoreSku(long skuId, int quantity, String orderNo) {
        if (quantity <= 0) {
            return;
        }
        InvStock current = stockRepository.findForUpdate(skuId)
                .orElseThrow(() -> new IllegalStateException(
                        "inv stock missing while restoring refund. orderNo=" + orderNo + ", skuId=" + skuId));
        String bizNo = "REFUND:" + orderNo + ":" + skuId;
        try {
            // 先写唯一流水，再改库存；唯一键冲突说明该退款已经回补过
            flowRepository.insert(skuId, bizNo, FLOW_RESTORE, quantity,
                    current.availableStock(), current.availableStock() + quantity, "退款回补普通库存");
        } catch (DuplicateKeyException e) {
            log.info("refund stock already restored, skip. orderNo={}, skuId={}", orderNo, skuId);
            return;
        }
        int rows = stockRepository.restore(skuId, quantity);
        if (rows == 0) {
            throw new IllegalStateException(
                    "inv stock row missing after refund restore. orderNo=" + orderNo + ", skuId=" + skuId);
        }
    }
}
