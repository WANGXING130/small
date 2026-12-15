package com.mall.trade.service;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.trade.api.dto.SeckillStockReservation;
import com.mall.trade.api.dto.SeckillStockReserveCommand;
import com.mall.trade.api.dto.SeckillStockReserveItem;
import com.mall.trade.api.port.InventoryAllocationPort;
import com.mall.trade.entity.InvStock;
import com.mall.trade.entity.SeckillAllocationReservation;
import com.mall.trade.entity.StockAllocation;
import com.mall.trade.entity.StockAllocationByBizNo;
import com.mall.trade.repository.InvStockFlowRepository;
import com.mall.trade.repository.InvStockRepository;
import com.mall.trade.repository.SeckillAllocationReservationRepository;
import com.mall.trade.repository.StockAllocationRepository;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import lombok.RequiredArgsConstructor;
/**
 * 普通库存侧的秒杀划拨实现。
 */
@Service
@RequiredArgsConstructor
public class InventoryAllocationService implements InventoryAllocationPort {

    private static final int DIRECTION_TO_SECKILL = 1;
    private static final int ALLOCATION_STATUS_SUCCESS = 1;

    private final InvStockRepository stockRepository;
    private final InvStockFlowRepository flowRepository;
    private final StockAllocationRepository allocationRepository;
    private final SeckillAllocationReservationRepository reservationRepository;
    private final ProductSkuService productSkuService;

    /**
     * 批量划拨：全部 SKU 在一个本地事务内完成，任一失败全部回滚。
     * 重复调用按 activityId 幂等。
     */
    @Override
    @Transactional
    public void reserveForSeckill(SeckillStockReserveCommand command) {
        List<SeckillStockReserveItem> items = normalize(command);
        long activityId = command.activityId();

        // 与 abort 共用预约行锁：abort 提交后，任何迟到的 reserve 都会被墓碑挡住
        reservationRepository.insertIfAbsent(activityId,
                SeckillAllocationReservation.STATUS_RESERVED);
        SeckillAllocationReservation reservation = reservationRepository
                .findForUpdate(activityId)
                .orElseThrow(() -> new IllegalStateException(
                        "allocation reservation missing: " + activityId));
        if (reservation.status() == SeckillAllocationReservation.STATUS_ABORTED) {
            throw new BizException(ErrorCode.ACTIVITY_NOT_READY, "活动创建已中止");
        }

        List<StockAllocation> existing = allocationRepository
                .findByActivityIdAndDirection(activityId, DIRECTION_TO_SECKILL);
        if (!existing.isEmpty()) {
            if (matches(existing, items)) {
                return;
            }
            throw new BizException(ErrorCode.IDEMPOTENCY_CONFLICT, "划拨请求与原请求不一致");
        }

        // 先统一校验商品，避免部分 SKU 已扣减后才发现下架
        for (SeckillStockReserveItem item : items) {
            productSkuService.requireOnSale(item.skuId());
        }

        try {
            for (SeckillStockReserveItem item : items) {
                int rows = stockRepository.deduct(item.skuId(), item.quantity());
                if (rows == 0) {
                    throw new BizException(ErrorCode.STOCK_NOT_ENOUGH);
                }
                InvStock after = stockRepository.find(item.skuId())
                        .orElseThrow(() -> new IllegalStateException(
                                "inv stock missing after allocation: " + item.skuId()));
                String bizNo = "ALLOC:" + activityId + ":" + item.skuId();
                flowRepository.insert(item.skuId(), bizNo, 4, item.quantity(),
                        after.availableStock() + item.quantity(), after.availableStock(),
                        "划拨到秒杀库存");
                allocationRepository.insert(activityId, item.skuId(), bizNo,
                        DIRECTION_TO_SECKILL, item.quantity());
            }
        } catch (DuplicateKeyException e) {
            // 并发重试会命中唯一键；回滚后由调用方用同一 activityId 重试即可读到幂等结果
            throw new BizException(ErrorCode.CONCURRENT_CONFLICT, "划拨请求并发冲突，请重试");
        }
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<SeckillStockReservation> findSeckillReservation(long activityId) {
        List<SeckillStockReserveItem> items = allocationRepository
                .findByActivityIdAndDirection(activityId, DIRECTION_TO_SECKILL).stream()
                .filter(row -> row.status() == ALLOCATION_STATUS_SUCCESS && row.recycled() == 0)
                .map(row -> new SeckillStockReserveItem(row.skuId(), row.quantity()))
                .toList();
        return items.isEmpty()
                ? Optional.empty()
                : Optional.of(new SeckillStockReservation(activityId, items));
    }

    /**
     * 幂等中止：释放全部未回收划拨，写入 ABORTED 墓碑。
     * 与 reserveForSeckill 通过同一预约行锁串行化，避免“abort 后又出现 late reserve”。
     */
    @Override
    @Transactional
    public void abortSeckillReservation(long activityId) {
        if (activityId <= 0) {
            throw new BizException(ErrorCode.PARAM_ERROR, "划拨活动ID非法");
        }
        // 无记录时直接插入 ABORTED 墓碑；有记录保持原状态，随后由 FOR UPDATE 串行化
        reservationRepository.insertIfAbsent(activityId,
                SeckillAllocationReservation.STATUS_ABORTED);
        reservationRepository.findForUpdate(activityId)
                .orElseThrow(() -> new IllegalStateException(
                        "allocation reservation missing: " + activityId));

        List<StockAllocation> active = allocationRepository
                .findByActivityIdAndDirection(activityId, DIRECTION_TO_SECKILL).stream()
                .filter(row -> row.status() == ALLOCATION_STATUS_SUCCESS
                        && row.recycled() == 0)
                .toList();
        for (StockAllocation row : active) {
            int restored = stockRepository.restore(row.skuId(), row.quantity());
            if (restored == 0) {
                throw new BizException(ErrorCode.SKU_NOT_FOUND,
                        "普通库存不存在: " + row.skuId());
            }
            InvStock invStock = stockRepository.find(row.skuId())
                    .orElseThrow(() -> new IllegalStateException(
                            "inv stock missing after abort release: " + row.skuId()));
            String bizNo = "ABORT:" + activityId + ":" + row.skuId();
            flowRepository.insert(row.skuId(), bizNo, 3, row.quantity(),
                    invStock.availableStock() - row.quantity(), invStock.availableStock(),
                    "活动创建中止释放");
            allocationRepository.insert(activityId, row.skuId(), bizNo, 2, row.quantity());
        }
        allocationRepository.markRecycledByActivity(activityId);
        reservationRepository.markAborted(activityId);
    }

    @Override
    @Transactional
    public void releaseFromSeckill(long activityId, long skuId, int remaining,
                                   String bizNo, String invRemark) {
        // 先按 biz_no 幂等占位，再回补库存/写流水；重复调用不会再次 restore。
        int inserted = allocationRepository.insertIfAbsent(
                activityId, skuId, bizNo, 2, remaining);
        if (inserted == 0) {
            StockAllocationByBizNo existing = allocationRepository.findByBizNo(bizNo)
                    .orElseThrow(() -> new IllegalStateException(
                            "stock allocation missing after duplicate bizNo: " + bizNo));
            if (existing.activityId() == activityId
                    && existing.skuId() == skuId
                    && existing.direction() == 2
                    && existing.status() == ALLOCATION_STATUS_SUCCESS
                    && existing.quantity() == remaining) {
                return;
            }
            throw new BizException(ErrorCode.IDEMPOTENCY_CONFLICT,
                    "释放请求与原请求不一致");
        }

        int restored = stockRepository.restore(skuId, remaining);
        if (restored == 0) {
            throw new BizException(ErrorCode.SKU_NOT_FOUND, "普通库存不存在: " + skuId);
        }
        InvStock invStock = stockRepository.find(skuId)
                .orElseThrow(() -> new IllegalStateException(
                        "inv stock missing after recycle: " + skuId));

        flowRepository.insert(skuId, bizNo, 3, remaining,
                invStock.availableStock() - remaining, invStock.availableStock(), invRemark);
    }

    @Override
    @Transactional
    public void markAllocationRecycled(long activityId) {
        allocationRepository.markRecycledByActivity(activityId);
    }

    private static List<SeckillStockReserveItem> normalize(SeckillStockReserveCommand command) {
        if (command == null || command.activityId() <= 0
                || command.items() == null || command.items().isEmpty()) {
            throw new BizException(ErrorCode.PARAM_ERROR, "划拨活动或 SKU 明细不能为空");
        }
        List<SeckillStockReserveItem> items = new ArrayList<>(command.items());
        if (items.stream().anyMatch(Objects::isNull)) {
            throw new BizException(ErrorCode.PARAM_ERROR, "划拨 SKU 明细不能为空");
        }
        items.sort(Comparator.comparingLong(SeckillStockReserveItem::skuId));
        Set<Long> seen = new HashSet<>();
        for (SeckillStockReserveItem item : items) {
            if (item.skuId() <= 0 || item.quantity() <= 0) {
                throw new BizException(ErrorCode.PARAM_ERROR, "划拨 SKU 或数量非法");
            }
            if (!seen.add(item.skuId())) {
                throw new BizException(ErrorCode.PARAM_ERROR, "划拨 SKU 重复: " + item.skuId());
            }
        }
        return List.copyOf(items);
    }

    private static boolean matches(List<StockAllocation> existing,
                                   List<SeckillStockReserveItem> requested) {
        if (existing.size() != requested.size()) {
            return false;
        }
        Map<Long, Integer> remaining = new HashMap<>();
        for (SeckillStockReserveItem item : requested) {
            remaining.put(item.skuId(), item.quantity());
        }
        for (StockAllocation allocation : existing) {
            if (allocation.direction() != DIRECTION_TO_SECKILL
                    || allocation.status() != ALLOCATION_STATUS_SUCCESS
                    || allocation.recycled() != 0) {
                return false;
            }
            Integer quantity = remaining.remove(allocation.skuId());
            if (quantity == null || quantity != allocation.quantity()) {
                return false;
            }
        }
        return remaining.isEmpty();
    }
}
