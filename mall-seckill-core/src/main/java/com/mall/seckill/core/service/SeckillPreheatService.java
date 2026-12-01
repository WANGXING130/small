package com.mall.seckill.core.service;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.seckill.core.entity.SeckillActivity;
import com.mall.seckill.core.entity.SeckillSku;
import com.mall.seckill.core.entity.SeckillStock;
import com.mall.seckill.core.redis.SeckillKeyBuilder;
import com.mall.seckill.core.repository.SeckillActivityRepository;
import com.mall.seckill.core.repository.SeckillOrderRepository;
import com.mall.seckill.core.repository.SeckillSkuRepository;
import com.mall.seckill.core.repository.SeckillStockRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 活动预热：活动快照 + 各 SKU 库存写入 Redis。
 */
@Service
public class SeckillPreheatService {

    private static final Logger log = LoggerFactory.getLogger(SeckillPreheatService.class);
    private static final Duration PREHEAT_LOCK_TTL = Duration.ofSeconds(60);
    private static final long POST_END_TTL_MILLIS = 24L * 60 * 60 * 1000;

    private final SeckillActivityRepository activityRepository;
    private final SeckillSkuRepository skuRepository;
    private final SeckillStockRepository stockRepository;
    private final SeckillOrderRepository orderRepository;
    private final StringRedisTemplate redis;
    private final SeckillKeyBuilder keys;

    public SeckillPreheatService(SeckillActivityRepository activityRepository,
                                 SeckillSkuRepository skuRepository,
                                 SeckillStockRepository stockRepository,
                                 SeckillOrderRepository orderRepository,
                                 StringRedisTemplate redis,
                                 SeckillKeyBuilder keys) {
        this.activityRepository = activityRepository;
        this.skuRepository = skuRepository;
        this.stockRepository = stockRepository;
        this.orderRepository = orderRepository;
        this.redis = redis;
        this.keys = keys;
    }

    public void preheat(long activityId) {
        SeckillActivity activity = activityRepository.findById(activityId)
                .orElseThrow(() -> new BizException(ErrorCode.ORDER_NOT_FOUND, "活动不存在"));
        LocalDateTime now = LocalDateTime.now();
        if (now.isAfter(activity.endTime())) {
            throw new BizException(ErrorCode.ACTIVITY_NOT_OPEN, "活动已结束，不能预热");
        }
        // 活动已开始但还没有订单时，允许补预热（演示/救援场景）；一旦产生订单则禁止覆盖。
        if (!now.isBefore(activity.startTime()) && orderRepository.countByActivity(activityId) > 0) {
            throw new BizException(ErrorCode.ACTIVITY_NOT_OPEN, "活动已开始且已有订单，禁止重新预热");
        }

        String lockKey = keys.preheatLockKey(activityId);
        Boolean locked = redis.opsForValue().setIfAbsent(lockKey, "1", PREHEAT_LOCK_TTL);
        if (!Boolean.TRUE.equals(locked)) {
            throw new BizException(ErrorCode.SYSTEM_BUSY, "预热正在进行中");
        }

        try {
            List<SeckillSku> skus = skuRepository.findByActivityId(activityId);
            if (skus.isEmpty()) {
                throw new BizException(ErrorCode.PARAM_ERROR, "活动未配置 SKU");
            }

            long startMillis = toEpochMillis(activity.startTime());
            long endMillis = toEpochMillis(activity.endTime());
            Instant expireAt = Instant.ofEpochMilli(endMillis + POST_END_TTL_MILLIS);

            Map<String, String> snapshot = new HashMap<>();
            snapshot.put("id", String.valueOf(activity.id()));
            snapshot.put("name", activity.name());
            snapshot.put("start", String.valueOf(startMillis));
            snapshot.put("end", String.valueOf(endMillis));
            snapshot.put("status", "1");
            snapshot.put("release_quota", activity.releaseQuotaOnCancel() ? "1" : "0");
            String activityKey = keys.activityKey(activityId);
            redis.opsForHash().putAll(activityKey, snapshot);
            redis.expireAt(activityKey, expireAt);

            for (SeckillSku sku : skus) {
                SeckillStock stock = stockRepository.find(activityId, sku.skuId())
                        .orElseThrow(() -> new BizException(ErrorCode.ACTIVITY_NOT_READY,
                                "SKU 库存不存在: " + sku.skuId()));
                String stockKey = keys.stockKey(activityId, sku.skuId());
                redis.opsForValue().set(stockKey, String.valueOf(stock.stock()));
                redis.expireAt(stockKey, expireAt);

                if (activity.preheatStatus() != 2) {
                    redis.delete(keys.stateKey(activityId, sku.skuId()));
                    redis.delete(keys.processedKey(activityId, sku.skuId()));
                    redis.delete(keys.pendingKey(activityId, sku.skuId()));
                    redis.delete(keys.pendingRetryKey(activityId, sku.skuId()));
                }
            }

            activityRepository.updatePreheatStatus(activityId, 2);
            log.info("activity preheated. activityId={}, skuCount={}", activityId, skus.size());
        } catch (RuntimeException e) {
            activityRepository.updatePreheatStatus(activityId, 3);
            throw e;
        } finally {
            redis.delete(lockKey);
        }
    }

    private static long toEpochMillis(LocalDateTime time) {
        return time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }
}
