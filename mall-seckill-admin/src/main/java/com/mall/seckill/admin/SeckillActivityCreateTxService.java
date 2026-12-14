package com.mall.seckill.admin;

import com.mall.infra.properties.OrderProperties;
import com.mall.seckill.api.dto.ActivityCreateRequest;
import com.mall.seckill.api.dto.SkuItem;
import com.mall.seckill.core.entity.SeckillSku;
import com.mall.seckill.core.properties.SeckillProperties;
import com.mall.seckill.core.repository.SeckillActivityRepository;
import com.mall.seckill.core.repository.SeckillSkuRepository;
import com.mall.seckill.core.repository.SeckillStockRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;

import lombok.RequiredArgsConstructor;

/**
 * 活动创建的两个本地短事务：
 * <ul>
 *   <li>Tx1：写草稿活动 + 停用 SKU；</li>
 *   <li>Tx2：CAS 激活活动 + 启用 SKU + 写秒杀库存。</li>
 * </ul>
 * 编排层不做事务，确保 trade 划拨不在 seckill 本地事务内。
 */
@Service
@RequiredArgsConstructor
public class SeckillActivityCreateTxService {

    private static final int MAX_ERROR_LENGTH = 512;

    private final SeckillActivityRepository activityRepository;
    private final SeckillSkuRepository skuRepository;
    private final SeckillStockRepository stockRepository;
    private final OrderProperties orderProperties;
    private final SeckillProperties seckillProperties;

    @Transactional
    public long createDraft(ActivityCreateRequest request, String requestId, Long operator) {
        long activityId = activityRepository.insertDraft(
                request.name(),
                requestId,
                request.startTime(),
                request.endTime(),
                orderProperties.getPayTimeoutSeconds(),
                seckillProperties.getCancel().isReleaseQuota(),
                operator);
        List<SkuItem> ordered = request.skus().stream()
                .sorted(Comparator.comparingLong(SkuItem::skuId))
                .toList();
        for (SkuItem item : ordered) {
            skuRepository.insertDraft(activityId, item.skuId(), item.price(), item.stock());
        }
        return activityId;
    }

    /**
     * CAS 激活：只有草稿/人工处理状态可激活，并同时启用 SKU、落 seckill_stock。
     *
     * @return false 表示状态已被并发改为其他状态（已激活/已中止等）
     */
    @Transactional
    public boolean activate(long activityId, Long operator) {
        int rows = activityRepository.activateCreation(activityId, operator);
        if (rows == 0) {
            return false;
        }
        skuRepository.enableByActivity(activityId);
        List<SeckillSku> skus = skuRepository.findByActivityId(activityId);
        if (skus.isEmpty()) {
            throw new IllegalStateException("activity has no sku rows: " + activityId);
        }
        for (SeckillSku sku : skus) {
            stockRepository.insert(activityId, sku.skuId(), sku.totalStock());
        }
        return true;
    }

    @Transactional
    public void markManual(long activityId, String failedStep, String lastError, Long operator) {
        activityRepository.markCreationManual(activityId, failedStep,
                truncate(lastError), operator);
    }

    @Transactional
    public int markAborting(long activityId, Long operator) {
        return activityRepository.markCreationAborting(activityId, operator);
    }

    @Transactional
    public void markAbortFailed(long activityId, String lastError, Long operator) {
        activityRepository.markAbortFailed(activityId, truncate(lastError), operator);
    }

    @Transactional
    public int markAborted(long activityId, String reason, Long operator) {
        return activityRepository.markCreationAborted(activityId, truncate(reason), operator);
    }

    private static String truncate(String value) {
        if (value == null) {
            return null;
        }
        return value.length() <= MAX_ERROR_LENGTH ? value : value.substring(0, MAX_ERROR_LENGTH);
    }
}
