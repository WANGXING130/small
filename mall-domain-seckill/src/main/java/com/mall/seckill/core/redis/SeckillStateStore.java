package com.mall.seckill.core.redis;

import com.mall.seckill.core.state.StateSnapshot;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * DCL 版状态与 processed Set 读取。
 */
@Component
public class SeckillStateStore {

    private final StringRedisTemplate redis;
    private final SeckillKeyBuilder keys;

    public SeckillStateStore(StringRedisTemplate redis, SeckillKeyBuilder keys) {
        this.redis = redis;
        this.keys = keys;
    }

    public Optional<StateSnapshot> get(long activityId, long skuId, long userId) {
        Object raw = redis.opsForHash().get(keys.stateKey(activityId, skuId), String.valueOf(userId));
        if (raw == null) {
            return Optional.empty();
        }
        return Optional.of(StateSnapshot.parse(raw.toString()));
    }

    public boolean isProcessed(long activityId, long skuId, String attempt) {
        if (attempt == null || attempt.isBlank()) {
            return false;
        }
        Boolean member = redis.opsForSet().isMember(keys.processedKey(activityId, skuId), attempt);
        return Boolean.TRUE.equals(member);
    }

    /**
     * pending 清单中的预占时间；空表示清单里没有这笔预占。
     */
    public Optional<Long> pendingScore(long activityId, long skuId, long userId, String attempt) {
        if (attempt == null || attempt.isBlank()) {
            return Optional.empty();
        }
        Double score = redis.opsForZSet().score(keys.pendingKey(activityId, skuId),
                userId + ":" + attempt);
        return score == null ? Optional.empty() : Optional.of(score.longValue());
    }
}
