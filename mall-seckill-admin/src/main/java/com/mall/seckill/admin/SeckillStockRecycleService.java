package com.mall.seckill.admin;

import com.mall.seckill.core.entity.SeckillSku;
import com.mall.infra.properties.JobProperties;
import com.mall.infra.properties.OrderProperties;
import com.mall.seckill.core.redis.SeckillKeyBuilder;
import com.mall.seckill.core.repository.SeckillActivityRepository;
import com.mall.seckill.core.repository.SeckillSkuRepository;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 活动结束库存回收 Job：DB 回收提交后清理该活动 Redis key。
 */
@Service
public class SeckillStockRecycleService {

    private static final Logger log = LoggerFactory.getLogger(SeckillStockRecycleService.class);

    private final SeckillActivityRepository activityRepository;
    private final SeckillSkuRepository skuRepository;
    private final SeckillStockRecycleTxService recycleTxService;
    private final StringRedisTemplate redis;
    private final SeckillKeyBuilder keys;
    private final JobProperties jobProperties;
    private final OrderProperties orderProperties;

    public SeckillStockRecycleService(SeckillActivityRepository activityRepository,
                                      SeckillSkuRepository skuRepository,
                                      SeckillStockRecycleTxService recycleTxService,
                                      StringRedisTemplate redis,
                                      SeckillKeyBuilder keys,
                                      JobProperties jobProperties,
                                      OrderProperties orderProperties) {
        this.activityRepository = activityRepository;
        this.skuRepository = skuRepository;
        this.recycleTxService = recycleTxService;
        this.redis = redis;
        this.keys = keys;
        this.jobProperties = jobProperties;
        this.orderProperties = orderProperties;
    }

    /**
     * grace 应覆盖支付超时；即使不满足，findRecyclable 也会跳过有未支付订单的活动。
     */
    @PostConstruct
    void checkRecycleWindow() {
        long grace = jobProperties.getRecycleGraceSeconds();
        int payTimeout = orderProperties.getPayTimeoutSeconds();
        if (grace <= payTimeout) {
            log.warn("seckill.job.recycle-grace-seconds ({}) <= seckill.order.pay-timeout-seconds ({}); "
                    + "recycle relies on the unpaid-order guard, please review config", grace, payTimeout);
        }
    }

    public int recycleEnded() {
        LocalDateTime cutoff = LocalDateTime.now()
                .minusSeconds(jobProperties.getRecycleGraceSeconds());
        List<Long> activityIds = activityRepository.findRecyclable(
                cutoff, jobProperties.getRecycleBatch());
        int recycled = 0;
        for (Long activityId : activityIds) {
            try {
                List<Long> skuIds = recycleTxService.recycle(activityId);
                if (skuIds.isEmpty()) {
                    continue;
                }
                cleanRedis(activityId, skuIds);
                recycled++;
            } catch (RuntimeException e) {
                log.error("recycle activity stock failed, retry next round. activityId={}",
                        activityId, e);
            }
        }
        return recycled;
    }

    /**
     * 管理端主动取消活动：释放剩余库存并清理 Redis。
     * 已取消/已回收时按 DB 中的 SKU 再清理一次，保证重试也能收敛。
     */
    public void cancel(long activityId) {
        List<Long> skuIds = recycleTxService.cancel(activityId);
        if (skuIds.isEmpty()) {
            skuIds = skuRepository.findByActivityId(activityId).stream()
                    .map(SeckillSku::skuId)
                    .toList();
        }
        cleanRedis(activityId, skuIds);
        log.info("activity cancelled and stock released. activityId={}, skus={}", activityId, skuIds);
    }

    private void cleanRedis(long activityId, List<Long> skuIds) {
        for (Long skuId : skuIds) {
            // 先关状态入口，避免在途消费者在 stock key 删除后 markFailed 把库存 key 重建出来
            redis.delete(keys.stateKey(activityId, skuId));
            redis.delete(keys.pendingKey(activityId, skuId));
            redis.delete(keys.processedKey(activityId, skuId));
            redis.delete(keys.stockKey(activityId, skuId));
        }
        redis.delete(keys.activityKey(activityId));
    }
}
