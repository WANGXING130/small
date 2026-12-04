package com.mall.seckill.core.service;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.seckill.api.dto.ActivityCreateRequest;
import com.mall.seckill.api.dto.SkuItem;
import com.mall.seckill.core.entity.SeckillActivity;
import com.mall.seckill.core.properties.SeckillProperties;
import com.mall.seckill.core.repository.SeckillActivityRepository;
import com.mall.seckill.core.repository.SeckillSkuRepository;
import com.mall.seckill.core.repository.SeckillStockRepository;
import com.mall.trade.repository.ProductSkuRepository;
import com.mall.trade.service.InventoryStockService;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 管理端活动创建：活动 + SKU + 库存。
 */
@Service
public class SeckillActivityAdminService {

    private final SeckillActivityRepository activityRepository;
    private final SeckillSkuRepository skuRepository;
    private final SeckillStockRepository stockRepository;
    private final SeckillProperties properties;
    private final InventoryStockService inventoryStockService;
    private final ProductSkuRepository productSkuRepository;
    private final SeckillStockRecycleService stockRecycleService;

    public SeckillActivityAdminService(SeckillActivityRepository activityRepository,
                                       SeckillSkuRepository skuRepository,
                                       SeckillStockRepository stockRepository,
                                       SeckillProperties properties,
                                       InventoryStockService inventoryStockService,
                                       ProductSkuRepository productSkuRepository,
                                       SeckillStockRecycleService stockRecycleService) {
        this.activityRepository = activityRepository;
        this.skuRepository = skuRepository;
        this.stockRepository = stockRepository;
        this.properties = properties;
        this.inventoryStockService = inventoryStockService;
        this.productSkuRepository = productSkuRepository;
        this.stockRecycleService = stockRecycleService;
    }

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
                    properties.getOrder().getPayTimeoutSeconds(),
                    properties.getCancel().isReleaseQuota());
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
            // 商品必须存在且上架，避免下架/缺失商品进入秒杀
            productSkuRepository.findById(item.skuId())
                    .filter(sku -> sku.status() == 1)
                    .orElseThrow(() -> new BizException(ErrorCode.SKU_NOT_FOUND,
                            "商品不存在或已下架: " + item.skuId()));
        }
        // 与普通下单/回补统一按 skuId 升序划拨，避免多 SKU 并发加锁死锁
        List<SkuItem> ordered = request.skus().stream()
                .sorted(Comparator.comparingLong(SkuItem::skuId))
                .toList();
        for (SkuItem item : ordered) {
            // 从普通库存划拨到秒杀库存；库存不足会抛 STOCK_NOT_ENOUGH，事务整体回滚
            inventoryStockService.reserveForSeckill(activityId, item.skuId(), item.stock());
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
