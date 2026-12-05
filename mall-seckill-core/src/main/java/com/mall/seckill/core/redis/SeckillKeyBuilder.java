package com.mall.seckill.core.redis;

import org.springframework.stereotype.Component;

/**
 * Redis key 规范（DCL 版）。
 *
 * stock/state/processed 参与同一个 Lua，使用 {aid:skuId} 同槽；
 * lock 不参与 Lua，不做 hash tag，避免再压库存分片。
 */
@Component
public class SeckillKeyBuilder {

    public String stockKey(long activityId, long skuId) {
        return "seckill:stock:{" + activityId + ":" + skuId + "}";
    }

    public String stateKey(long activityId, long skuId) {
        return "seckill:state:{" + activityId + ":" + skuId + "}";
    }

    public String processedKey(long activityId, long skuId) {
        return "seckill:processed:{" + activityId + ":" + skuId + "}";
    }

    /**
     * 待处理清单：member = userId:attempt，score = 预占时间。
     * 与 stock/state 同槽，保证可以在同一个 Lua 中原子写入。
     */
    public String pendingKey(long activityId, long skuId) {
        return "seckill:pending:{" + activityId + ":" + skuId + "}";
    }

    /**
     * 待处理清单的重投次数，field = userId:attempt。
     */
    public String pendingRetryKey(long activityId, long skuId) {
        return "seckill:pending-retry:{" + activityId + ":" + skuId + "}";
    }

    public String lockKey(long activityId, long skuId, long userId) {
        // 锁不参与 Lua，不使用 hash tag；activity-first 便于排查，且与参数顺序一致
        return "seckill:lock:" + activityId + ":" + skuId + ":" + userId;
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
