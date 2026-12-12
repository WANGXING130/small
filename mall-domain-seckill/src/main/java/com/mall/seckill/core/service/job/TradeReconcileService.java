package com.mall.seckill.core.service.job;

import com.mall.seckill.core.entity.SeckillActivity;
import com.mall.seckill.core.entity.SeckillSku;
import com.mall.seckill.core.entity.SeckillStock;
import com.mall.seckill.core.entity.TradeReconcileResult;
import com.mall.seckill.core.properties.SeckillProperties;
import com.mall.seckill.core.redis.SeckillKeyBuilder;
import com.mall.seckill.core.redis.SeckillStateStore;
import com.mall.seckill.core.repository.SeckillActivityRepository;
import com.mall.seckill.core.repository.SeckillSkuRepository;
import com.mall.seckill.core.repository.SeckillStockRepository;
import com.mall.seckill.core.state.SeckillStateStatus;
import com.mall.seckill.core.state.StateSnapshot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 交易/库存对账（只报告）：
 * - Redis 秒杀库存为负或大于 DB 库存；
 * - 超时仍为 PENDING 的预占；
 * - 只处理最近活动，单轮有上限，避免全量扫描。
 */
@Service
public class TradeReconcileService {

    private static final Logger log = LoggerFactory.getLogger(TradeReconcileService.class);
    private static final int MAX_PENDING_SCAN = 100;
    private final AtomicLong activityCursor = new AtomicLong(0);

    private final SeckillActivityRepository activityRepository;
    private final SeckillSkuRepository skuRepository;
    private final SeckillStockRepository stockRepository;
    private final SeckillStateStore stateStore;
    private final StringRedisTemplate redis;
    private final SeckillKeyBuilder keys;
    private final SeckillProperties properties;

    public TradeReconcileService(SeckillActivityRepository activityRepository,
                                 SeckillSkuRepository skuRepository,
                                 SeckillStockRepository stockRepository,
                                 SeckillStateStore stateStore,
                                 StringRedisTemplate redis,
                                 SeckillKeyBuilder keys,
                                 SeckillProperties properties) {
        this.activityRepository = activityRepository;
        this.skuRepository = skuRepository;
        this.stockRepository = stockRepository;
        this.stateStore = stateStore;
        this.redis = redis;
        this.keys = keys;
        this.properties = properties;
    }

    public TradeReconcileResult reconcile(int activityLimit) {
        LocalDateTime now = LocalDateTime.now();
        List<SeckillActivity> activities = activityRepository.findCompensatableAfter(
                now, activityCursor.get(), activityLimit);
        if (activities.isEmpty()) {
            activityCursor.set(0);
            return new TradeReconcileResult(0, 0);
        }
        int scanned = 0;
        int anomalies = 0;

        for (SeckillActivity activity : activities) {
            scanned++;
            List<SeckillSku> skus = skuRepository.findByActivityId(activity.id());
            for (SeckillSku sku : skus) {
                anomalies += checkStock(activity, sku.skuId(), now);
                anomalies += checkStalePending(activity.id(), sku.skuId());
            }
        }

        if (activities.size() < activityLimit) {
            activityCursor.set(0);
        } else {
            activityCursor.set(activities.get(activities.size() - 1).id());
        }

        if (anomalies > 0) {
            log.warn("trade reconcile finished: activities={}, anomalies={}", scanned, anomalies);
        }
        return new TradeReconcileResult(scanned, anomalies);
    }

    private int checkStock(SeckillActivity activity, long skuId, LocalDateTime now) {
        long activityId = activity.id();
        String raw;
        try {
            raw = redis.opsForValue().get(keys.stockKey(activityId, skuId));
        } catch (RuntimeException e) {
            log.warn("trade reconcile read redis stock failed. activityId={}, skuId={}", activityId, skuId, e);
            return 0;
        }
        if (raw == null) {
            Optional<SeckillStock> dbStock = stockRepository.find(activityId, skuId);
            boolean active = !now.isBefore(activity.startTime()) && !now.isAfter(activity.endTime());
            if (active && dbStock.isPresent() && dbStock.get().stock() > 0) {
                log.warn("trade reconcile redis stock missing for active activity. activityId={}, skuId={}, db={}",
                        activityId, skuId, dbStock.get().stock());
                return 1;
            }
            return 0;
        }
        int redisStock;
        try {
            redisStock = Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            log.warn("trade reconcile invalid redis stock. activityId={}, skuId={}, raw={}",
                    activityId, skuId, raw);
            return 1;
        }
        Optional<SeckillStock> dbStock = stockRepository.find(activityId, skuId);
        if (dbStock.isEmpty()) {
            log.warn("trade reconcile db stock missing. activityId={}, skuId={}", activityId, skuId);
            return 1;
        }
        int db = dbStock.get().stock();
        if (redisStock < 0 || redisStock > db) {
            log.warn("trade reconcile stock mismatch. activityId={}, skuId={}, redis={}, db={}",
                    activityId, skuId, redisStock, db);
            return 1;
        }
        return 0;
    }

    private int checkStalePending(long activityId, long skuId) {
        long cutoff = System.currentTimeMillis() - properties.getPending().getTimeoutMillis() * 2;
        Set<String> members;
        try {
            members = redis.opsForZSet().rangeByScore(keys.pendingKey(activityId, skuId),
                    0, cutoff, 0, MAX_PENDING_SCAN);
        } catch (RuntimeException e) {
            log.warn("trade reconcile read pending failed. activityId={}, skuId={}", activityId, skuId, e);
            return 0;
        }
        if (members == null || members.isEmpty()) {
            return 0;
        }
        int anomalies = 0;
        for (String member : members) {
            int sep = member.indexOf(':');
            if (sep <= 0) {
                continue;
            }
            try {
                long userId = Long.parseLong(member.substring(0, sep));
                Optional<StateSnapshot> state = stateStore.get(activityId, skuId, userId);
                if (state.isPresent() && state.get().status() == SeckillStateStatus.PENDING) {
                    log.warn("trade reconcile stale pending. activityId={}, skuId={}, member={}",
                            activityId, skuId, member);
                    anomalies++;
                }
            } catch (RuntimeException e) {
                log.warn("trade reconcile pending member failed. member={}", member, e);
            }
        }
        return anomalies;
    }
}
