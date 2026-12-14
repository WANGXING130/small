package com.mall.seckill.admin;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.seckill.api.dto.ActivityCreateRequest;
import com.mall.seckill.api.dto.SkuItem;
import com.mall.seckill.core.entity.SeckillActivity;
import com.mall.infra.properties.OrderProperties;
import com.mall.seckill.core.properties.SeckillProperties;
import com.mall.seckill.core.repository.SeckillActivityRepository;
import com.mall.seckill.core.repository.SeckillSkuRepository;
import com.mall.seckill.core.repository.SeckillStockRepository;
import com.mall.trade.api.dto.SeckillStockReserveCommand;
import com.mall.trade.api.dto.SeckillStockReserveItem;
import com.mall.trade.api.port.InventoryAllocationPort;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import lombok.RequiredArgsConstructor;
/**
 * 管理端活动创建：活动 + SKU + 库存。
 *
 * <p>库存划拨只通过 {@link InventoryAllocationPort} 访问 trade 域，不再依赖 trade 实现。
 * 当前仍由本方法的外层事务兜底；下一步会拆成“占位活动 + Saga 恢复”，由 trade 端口
 * 自己管理本地事务。</p>
 */
@Service
@RequiredArgsConstructor
public class SeckillActivityAdminService {

    private final SeckillActivityRepository activityRepository;
    private final SeckillSkuRepository skuRepository;
    private final SeckillStockRepository stockRepository;
    private final OrderProperties orderProperties;
    private final SeckillProperties seckillProperties;
    private final InventoryAllocationPort inventoryAllocationPort;
    private final SeckillStockRecycleService stockRecycleService;



    @Transactional
    public long create(ActivityCreateRequest request) {
        if (request.name() == null || request.name().isBlank()) {
            throw new BizException(ErrorCode.PARAM_ERROR, "活动名称不能为空");
        }
        if (!request.startTime().isBefore(request.endTime())) {
            throw new BizException(ErrorCode.PARAM_ERROR, "开始时间必须早于结束时间");
        }
        if (request.skus() == null || request.skus().isEmpty()) {
            throw new BizException(ErrorCode.PARAM_ERROR, "至少配置一个 SKU");
        }

        String requestId = request.clientRequestId();
        if (requestId != null && requestId.isBlank()) {
            requestId = null;
        }
        if (requestId != null) {
            Optional<Long> existing = activityRepository.findIdByRequestId(requestId);
            if (existing.isPresent()) {
                SeckillActivity activity = activityRepository.findById(existing.get())
                        .orElseThrow(() -> new BizException(ErrorCode.SYSTEM_BUSY));
                if (!activity.name().equals(request.name())
                        || !activity.startTime().equals(request.startTime())
                        || !activity.endTime().equals(request.endTime())) {
                    throw new BizException(ErrorCode.IDEMPOTENCY_CONFLICT);
                }
                return existing.get();
            }
        }

        long activityId;
        try {
            activityId = activityRepository.insert(
                    request.name(),
                    requestId,
                    request.startTime(),
                    request.endTime(),
                    orderProperties.getPayTimeoutSeconds(),
                    seckillProperties.getCancel().isReleaseQuota());
        } catch (DuplicateKeyException e) {
            return activityRepository.findIdByRequestId(requestId)
                    .orElseThrow(() -> new BizException(ErrorCode.SYSTEM_BUSY, "活动创建冲突，请重试"));
        }

        Set<Long> seen = new HashSet<>();
        for (SkuItem item : request.skus()) {
            if (item.skuId() == null || !seen.add(item.skuId())) {
                throw new BizException(ErrorCode.PARAM_ERROR, "SKU 重复或为空: " + item.skuId());
            }
            if (item.price() == null || item.price().signum() <= 0 || item.stock() == null || item.stock() <= 0) {
                throw new BizException(ErrorCode.PARAM_ERROR, "SKU 价格或库存非法: " + item.skuId());
            }
        }
        // 与普通下单/回补统一按 skuId 升序划拨，避免多 SKU 并发加锁死锁
        List<SkuItem> ordered = request.skus().stream()
                .sorted(Comparator.comparingLong(SkuItem::skuId))
                .toList();
        // 商品上下架校验、库存扣减和划拨流水都在 trade 本地事务内完成；重复请求按 activityId 幂等
        List<SeckillStockReserveItem> reserveItems = ordered.stream()
                .map(item -> new SeckillStockReserveItem(item.skuId(), item.stock()))
                .toList();
        inventoryAllocationPort.reserveForSeckill(
                new SeckillStockReserveCommand(activityId, reserveItems));
        for (SkuItem item : ordered) {
            skuRepository.insert(activityId, item.skuId(), item.price(), item.stock());
            stockRepository.insert(activityId, item.skuId(), item.stock());
        }
        return activityId;
    }

    /**
     * 取消活动并立即释放剩余秒杀库存；有未支付订单时抛 409。
     */
    public void cancel(long activityId) {
        stockRecycleService.cancel(activityId);
    }
}
