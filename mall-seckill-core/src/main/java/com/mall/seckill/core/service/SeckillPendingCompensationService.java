package com.mall.seckill.core.service;

import com.mall.seckill.core.entity.SeckillActivity;
import com.mall.seckill.core.entity.SeckillOrder;
import com.mall.seckill.core.entity.SeckillSku;
import com.mall.seckill.core.mq.SeckillMessagePublisher;
import com.mall.seckill.core.mq.SeckillOrderMessage;
import com.mall.seckill.core.properties.SeckillProperties;
import com.mall.seckill.core.redis.SeckillKeyBuilder;
import com.mall.seckill.core.redis.SeckillLuaExecutor;
import com.mall.seckill.core.redis.SeckillStateStore;
import com.mall.seckill.core.repository.SeckillActivityRepository;
import com.mall.seckill.core.repository.SeckillOrderRepository;
import com.mall.seckill.core.repository.SeckillSkuRepository;
import com.mall.seckill.core.state.SeckillStateStatus;
import com.mall.seckill.core.state.StateSnapshot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * pending 补偿任务（方案 A）：
 * - 状态 SUCCESS/CANCELLED/FAILED 或 attempt 不匹配：清理 pending；
 * - 订单已存在但状态 PENDING：补写 SUCCESS；
 * - PENDING 超过 stale：重投消息（attempt 不变，消费者幂等）；
 * - 超过回滚阈值默认仅告警，不自动回滚（auto-rollback-enabled=false）。
 */
@Service
public class SeckillPendingCompensationService {

    private static final Logger log = LoggerFactory.getLogger(SeckillPendingCompensationService.class);

    private final SeckillActivityRepository activityRepository;
    private final SeckillSkuRepository skuRepository;
    private final SeckillOrderRepository orderRepository;
    private final SeckillStateStore stateStore;
    private final SeckillLuaExecutor luaExecutor;
    private final SeckillMessagePublisher publisher;
    private final StringRedisTemplate redis;
    private final SeckillKeyBuilder keys;
    private final SeckillProperties properties;

    public SeckillPendingCompensationService(SeckillActivityRepository activityRepository,
                                             SeckillSkuRepository skuRepository,
                                             SeckillOrderRepository orderRepository,
                                             SeckillStateStore stateStore,
                                             SeckillLuaExecutor luaExecutor,
                                             SeckillMessagePublisher publisher,
                                             StringRedisTemplate redis,
                                             SeckillKeyBuilder keys,
                                             SeckillProperties properties) {
        this.activityRepository = activityRepository;
        this.skuRepository = skuRepository;
        this.orderRepository = orderRepository;
        this.stateStore = stateStore;
        this.luaExecutor = luaExecutor;
        this.publisher = publisher;
        this.redis = redis;
        this.keys = keys;
        this.properties = properties;
    }

    public int compensate() {
        long now = System.currentTimeMillis();
        long staleCutoff = now - properties.getPending().getStaleSeconds() * 1000L;
        long rollbackCutoff = now - properties.getPending().getRollbackSeconds() * 1000L;
        int processed = 0;

        List<SeckillActivity> activities = activityRepository.findCompensatable(LocalDateTime.now());
        for (SeckillActivity activity : activities) {
            List<SeckillSku> skus = skuRepository.findByActivityId(activity.id());
            for (SeckillSku sku : skus) {
                processed += compensateSku(activity, sku, staleCutoff, rollbackCutoff);
            }
        }
        return processed;
    }

    private int compensateSku(SeckillActivity activity, SeckillSku sku,
                              long staleCutoff, long rollbackCutoff) {
        String pendingKey = keys.pendingKey(activity.id(), sku.skuId());
        Set<ZSetOperations.TypedTuple<String>> tuples = redis.opsForZSet().rangeByScoreWithScores(
                pendingKey, 0, staleCutoff, 0, properties.getPending().getScanBatch());
        if (tuples == null || tuples.isEmpty()) {
            return 0;
        }

        int processed = 0;
        for (ZSetOperations.TypedTuple<String> tuple : tuples) {
            String member = tuple.getValue();
            Double score = tuple.getScore();
            if (member == null) {
                continue;
            }
            String[] parts = member.split(":", 2);
            if (parts.length != 2) {
                log.warn("invalid pending member, removing. member={}", member);
                redis.opsForZSet().remove(pendingKey, member);
                continue;
            }
            long userId;
            String attempt = parts[1];
            try {
                userId = Long.parseLong(parts[0]);
            } catch (NumberFormatException e) {
                log.warn("invalid pending userId, removing. member={}", member);
                redis.opsForZSet().remove(pendingKey, member);
                continue;
            }

            Optional<StateSnapshot> stateOpt = stateStore.get(activity.id(), sku.skuId(), userId);
            if (stateOpt.isEmpty()) {
                log.error("pending exists but state is missing, manual check required. activityId={}, skuId={}, member={}",
                        activity.id(), sku.skuId(), member);
                continue;
            }
            StateSnapshot state = stateOpt.get();
            if (state.status() != SeckillStateStatus.PENDING) {
                redis.opsForZSet().remove(pendingKey, member);
                processed++;
                continue;
            }
            if (!attempt.equals(state.attempt())) {
                log.warn("stale pending member, removing. stateAttempt={}, member={}", state.attempt(), member);
                redis.opsForZSet().remove(pendingKey, member);
                processed++;
                continue;
            }

            Optional<SeckillOrder> order = orderRepository.findByActivitySkuUser(
                    activity.id(), sku.skuId(), userId);
            if (order.isPresent()) {
                boolean transitioned = luaExecutor.markSuccess(activity.id(), sku.skuId(), userId,
                        attempt, order.get().orderNo());
                if (!transitioned) {
                    log.warn("pending compensation found order but state transition failed. member={}", member);
                }
                redis.opsForZSet().remove(pendingKey, member);
                processed++;
                continue;
            }

            if (score != null && score <= rollbackCutoff) {
                if (!properties.getPending().isAutoRollbackEnabled()) {
                    log.error("pending exceeded rollback threshold, auto-rollback disabled, "
                                    + "manual action required. activityId={}, skuId={}, member={}, ageMs={}",
                            activity.id(), sku.skuId(), member, System.currentTimeMillis() - score.longValue());
                    continue;
                }
                boolean transitioned = luaExecutor.markFailed(activity.id(), sku.skuId(), userId, attempt);
                if (!transitioned) {
                    log.error("auto-rollback state transition failed. member={}", member);
                }
                redis.opsForZSet().remove(pendingKey, member);
                processed++;
                continue;
            }

            try {
                publisher.publish(new SeckillOrderMessage(attempt, activity.id(), sku.skuId(), userId, 1));
                processed++;
            } catch (RuntimeException e) {
                log.error("republish pending message failed. member={}", member, e);
            }
        }
        return processed;
    }
}
