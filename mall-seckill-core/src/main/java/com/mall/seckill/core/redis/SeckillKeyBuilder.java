package com.mall.seckill.core.redis;

import org.springframework.stereotype.Component;

/**
 * Redis key 规范。
 *
 * <p>参与同一个 Lua 脚本的 key 统一使用 {aid:skuId} 作为 hash tag，
 * 保证 Redis Cluster 下落在同一 slot，同时不同 SKU 分散到不同节点。</p>
 */
@Component
public class SeckillKeyBuilder {

    public String stockKey(long activityId, long skuId) {
        return "seckill:stock:{" + activityId + ":" + skuId + "}";
    }

    /**
     * Hash: field = userId, value = PENDING:attempt / SUCCESS:attempt:orderNo / FAILED:attempt / CANCELLED:attempt:orderNo
     */
    public String stateKey(long activityId, long skuId) {
        return "seckill:state:{" + activityId + ":" + skuId + "}";
    }

    /**
     * ZSet: member = userId:attempt, score = 入队时间。
     */
    public String pendingKey(long activityId, long skuId) {
        return "seckill:pending:{" + activityId + ":" + skuId + "}";
    }

    public String activityKey(long activityId) {
        return "seckill:activity:{" + activityId + "}";
    }

    public String tokenKey(long activityId, long skuId, long userId) {
        return "seckill:token:{" + activityId + ":" + skuId + "}:" + userId;
    }

    public String preheatLockKey(long activityId) {
        return "seckill:preheat:lock:{" + activityId + "}";
    }
}
