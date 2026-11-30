package com.mall.seckill.core.redis;

import com.mall.seckill.core.state.StateSnapshot;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * 用户维度秒杀状态存取。状态 Hash 与库存 key 使用同一个 hash tag，保证 Lua 同槽。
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

    /**
     * 去重优化：attempt 已进入终态并写入 processed Set。
     * 注意：正确性以 state 内的 attempt 为准，Set 丢失/过期不影响归属判断。
     */
    public boolean isProcessed(long activityId, long skuId, String attempt) {
        if (attempt == null || attempt.isBlank()) {
            return false;
        }
        Boolean member = redis.opsForSet().isMember(keys.processedKey(activityId, skuId), attempt);
        return Boolean.TRUE.equals(member);
    }

    public void zremPending(long activityId, long skuId, long userId, String attempt) {
        if (attempt == null || attempt.isBlank()) {
            return;
        }
        redis.opsForZSet().remove(keys.pendingKey(activityId, skuId), pendingMember(userId, attempt));
    }

    public static String pendingMember(long userId, String attempt) {
        return userId + ":" + attempt;
    }
}
