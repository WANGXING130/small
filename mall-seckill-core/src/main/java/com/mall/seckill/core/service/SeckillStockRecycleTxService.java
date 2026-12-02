package com.mall.seckill.core.service;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.seckill.core.entity.SeckillActivity;
import com.mall.seckill.core.entity.SeckillStock;
import com.mall.seckill.core.repository.SeckillActivityRepository;
import com.mall.seckill.core.repository.SeckillOrderRepository;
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
 * 回收延迟由 Job 的 graceSeconds 控制，需覆盖普通订单支付超时。
 * 事务第一步用一条 SELECT ... FOR UPDATE 锁住该活动全部库存行（同时成为事务的当前读），
 * 之后再做未支付订单检查；这样检查会基于上锁后的快照，拦住“扫描后、回收前”新创建的订单。
 */
@Service
public class SeckillStockRecycleTxService {

    private final SeckillActivityRepository activityRepository;
    private final SeckillStockRepository stockRepository;
    private final SeckillOrderRepository orderRepository;
    private final StockFlowRepository stockFlowRepository;
    private final StockAllocationRepository allocationRepository;
    private final InvStockRepository invStockRepository;
    private final InvStockFlowRepository invStockFlowRepository;

    public SeckillStockRecycleTxService(SeckillActivityRepository activityRepository,
                                        SeckillStockRepository stockRepository,
                                        SeckillOrderRepository orderRepository,
                                        StockFlowRepository stockFlowRepository,
                                        StockAllocationRepository allocationRepository,
                                        InvStockRepository invStockRepository,
                                        InvStockFlowRepository invStockFlowRepository) {
        this.activityRepository = activityRepository;
        this.stockRepository = stockRepository;
        this.orderRepository = orderRepository;
        this.stockFlowRepository = stockFlowRepository;
        this.allocationRepository = allocationRepository;
        this.invStockRepository = invStockRepository;
        this.invStockFlowRepository = invStockFlowRepository;
    }

    /**
     * @return 该活动下需要清理 Redis key 的 skuId；空表示已被其他实例回收，或本轮因未支付订单放弃
     */
    @Transactional
    public List<Long> recycle(long activityId) {
        // 第一条语句就是当前读 + 行锁：阻断在途消费者继续扣减，并让后续普通读基于上锁后的快照。
        List<SeckillStock> lockedStocks = stockRepository.findAllForUpdate(activityId);
        if (lockedStocks.isEmpty()) {
            activityRepository.markRecycled(activityId);
            return List.of();
        }

        if (orderRepository.existsUnpaidByActivity(activityId)) {
            // 扫描后出现了新的未支付订单：本轮放弃，事务提交为“无变更”
            return List.of();
        }

        int rows = activityRepository.markRecycled(activityId);
        if (rows == 0) {
            return List.of();
        }
        return releaseStock(activityId, lockedStocks, "RECYCLE", "秒杀库存回收", "活动结束库存回收");
    }

    /**
     * 主动取消活动：待开始/进行中可用，释放剩余秒杀库存并标记已回收。
     * 有未支付订单时拒绝，避免关单回补到已清零的秒杀库存。
     *
     * @return 需要清理 Redis key 的 skuId；空表示已是取消/回收状态
     */
    @Transactional
    public List<Long> cancel(long activityId) {
        List<SeckillStock> lockedStocks = stockRepository.findAllForUpdate(activityId);
        SeckillActivity activity = activityRepository.findById(activityId)
                .orElseThrow(() -> new BizException(ErrorCode.ACTIVITY_NOT_FOUND));

        if (activity.status() == 4) {
            return List.of();
        }
        if (activity.status() == 3) {
            throw new BizException(ErrorCode.PARAM_ERROR, "活动已结束，库存由回收 Job 处理");
        }
        if (orderRepository.existsUnpaidByActivity(activityId)) {
            throw new BizException(ErrorCode.ORDER_STATUS_ILLEGAL, "存在未支付订单，无法取消活动");
        }

        int rows = activityRepository.markCancelled(activityId);
        if (rows == 0) {
            return List.of();
        }
        return releaseStock(activityId, lockedStocks, "CANCEL", "活动取消库存释放", "活动取消库存释放");
    }

    private List<Long> releaseStock(long activityId, List<SeckillStock> lockedStocks,
                                    String bizPrefix, String invRemark, String stockRemark) {
        List<Long> skuIds = new ArrayList<>();
        for (SeckillStock stock : lockedStocks) {
            long skuId = stock.skuId();
            skuIds.add(skuId);
            int remaining = stock.stock();
            if (remaining <= 0) {
                continue;
            }

            String bizNo = bizPrefix + ":" + activityId + ":" + skuId;
            int restored = invStockRepository.restore(skuId, remaining);
            if (restored == 0) {
                throw new BizException(ErrorCode.SKU_NOT_FOUND, "普通库存不存在: " + skuId);
            }
            InvStock invStock = invStockRepository.find(skuId)
                    .orElseThrow(() -> new IllegalStateException(
                            "inv stock missing after recycle: " + skuId));

            invStockFlowRepository.insert(skuId, bizNo, 3, remaining,
                    invStock.availableStock() - remaining, invStock.availableStock(), invRemark);
            allocationRepository.insert(activityId, skuId, bizNo, 2, remaining);
            stockRepository.clearStock(activityId, skuId);
            stockFlowRepository.insert(activityId, skuId, bizNo, 4, remaining,
                    remaining, 0, stockRemark);
        }
        return skuIds;
    }
}
