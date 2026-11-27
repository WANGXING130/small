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
