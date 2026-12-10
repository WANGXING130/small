package com.mall.seckill.core.redis;

import com.mall.seckill.core.properties.SeckillProperties;
import com.mall.seckill.core.service.SeckillActivityGuard;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * DCL 版状态机 Lua 执行器：
 * - state 记录 PENDING:<attempt>；
 * - processed Set 记录终态 attempt；
 * - pending ZSet 记录尚未结案的预占，供恢复 Job 扫描。
 */
@Component
public class SeckillLuaExecutor {

    private final StringRedisTemplate redis;
    private final SeckillKeyBuilder keys;
    private final SeckillProperties properties;
    private final SeckillActivityGuard activityGuard;
    private final DefaultRedisScript<String> deductScript;
    private final DefaultRedisScript<Long> successScript;
    private final DefaultRedisScript<Long> failScript;
    private final DefaultRedisScript<Long> cancelScript;
    private final DefaultRedisScript<Long> refundScript;
    private final DefaultRedisScript<Long> repairScript;
    private final DefaultRedisScript<Long> supersedeScript;

    public SeckillLuaExecutor(StringRedisTemplate redis, SeckillKeyBuilder keys,
                              SeckillProperties properties, SeckillActivityGuard activityGuard) {
        this.redis = redis;
        this.keys = keys;
        this.properties = properties;
        this.activityGuard = activityGuard;
        this.deductScript = loadScript("lua/seckill_state_deduct.lua", String.class);
        this.successScript = loadScript("lua/seckill_state_success.lua", Long.class);
        this.failScript = loadScript("lua/seckill_state_fail.lua", Long.class);
        this.cancelScript = loadScript("lua/seckill_state_cancel.lua", Long.class);
        this.refundScript = loadScript("lua/seckill_state_refund.lua", Long.class);
        this.repairScript = loadScript("lua/seckill_state_repair.lua", Long.class);
        this.supersedeScript = loadScript("lua/seckill_state_supersede.lua", Long.class);
    }

    public String deduct(long activityId, long skuId, long userId, String attempt,
                         long ttlSeconds, long nowMillis, boolean allowRetryCancelled) {
        String result = redis.execute(deductScript,
                List.of(keys.stockKey(activityId, skuId),
                        keys.stateKey(activityId, skuId),
                        keys.pendingKey(activityId, skuId)),
                String.valueOf(userId),
                attempt,
                String.valueOf(ttlSeconds),
                allowRetryCancelled ? "1" : "0",
                String.valueOf(nowMillis));
        if (result == null) {
            throw new IllegalStateException("Redis Lua deduct returned null");
        }
        return result;
    }

    public boolean markSuccess(long activityId, long skuId, long userId, String attempt, String orderNo) {
        Long result = redis.execute(successScript,
                List.of(keys.stateKey(activityId, skuId),
                        keys.processedKey(activityId, skuId),
                        keys.pendingKey(activityId, skuId)),
                String.valueOf(userId), attempt, orderNo,
                String.valueOf(processedTtlSeconds()));
        return result != null && result == 1L;
    }

    public boolean markFailed(long activityId, long skuId, long userId, String attempt) {
        Long result = redis.execute(failScript,
                List.of(keys.stockKey(activityId, skuId),
                        keys.stateKey(activityId, skuId),
                        keys.processedKey(activityId, skuId),
                        keys.pendingKey(activityId, skuId)),
                String.valueOf(userId), attempt,
                String.valueOf(processedTtlSeconds()));
        return result != null && result == 1L;
    }

    public boolean markCancelled(long activityId, long skuId, long userId, String attempt, String orderNo) {
        Long result = redis.execute(cancelScript,
                List.of(keys.stockKey(activityId, skuId),
                        keys.stateKey(activityId, skuId),
                        keys.processedKey(activityId, skuId),
                        keys.pendingKey(activityId, skuId)),
                String.valueOf(userId), attempt, orderNo,
                String.valueOf(processedTtlSeconds()));
        return result != null && result == 1L;
    }

    /**
     * 秒杀退款终态：只改 Redis state/processed/pending，不改秒杀 stock。
     */
    public boolean markRefunded(long activityId, long skuId, long userId, String attempt, String orderNo) {
        Long result = redis.execute(refundScript,
                List.of(keys.stockKey(activityId, skuId),
                        keys.stateKey(activityId, skuId),
                        keys.processedKey(activityId, skuId),
                        keys.pendingKey(activityId, skuId)),
                String.valueOf(userId), attempt == null ? "" : attempt, orderNo,
                String.valueOf(processedTtlSeconds()), String.valueOf(stateTtlSeconds(activityId)));
        return result != null && result == 1L;
    }

    /**
     * 本 attempt 的预占被另一个 attempt 的活跃订单取代：
     * 释放本 attempt 的库存预占，并把 state 写成旧订单的终态。
     * 只有当前 state 恰好是本 attempt 的 PENDING 时才会执行。
     */
    public boolean supersede(long activityId, long skuId, long userId, String attempt,
                             String targetState) {
        Long result = redis.execute(supersedeScript,
                List.of(keys.stockKey(activityId, skuId),
                        keys.stateKey(activityId, skuId),
                        keys.processedKey(activityId, skuId),
                        keys.pendingKey(activityId, skuId)),
                String.valueOf(userId), attempt, targetState,
                String.valueOf(processedTtlSeconds()), String.valueOf(stateTtlSeconds(activityId)));
        return result != null && result == 1L;
    }

    /**
     * 修复 state 已缺失的 pending 残留。只有从 pending 清单移除成功的调用方才会结算/回补。
     *
     * @param targetState  非空时补写该状态（如 SUCCESS:orderNo / CANCELLED:orderNo）；
     *                     空字符串表示保持 state 缺失，允许用户重试
     * @param restoreStock 是否回补库存
     * @return 1 已处理；2 已处理但 stock key 缺失、未回补；0 无需处理
     */
    public int repairMissingReservation(long activityId, long skuId, long userId,
                                        String attempt, String targetState, boolean restoreStock) {
        Long result = redis.execute(repairScript,
                List.of(keys.stockKey(activityId, skuId),
                        keys.stateKey(activityId, skuId),
                        keys.processedKey(activityId, skuId),
                        keys.pendingKey(activityId, skuId)),
                String.valueOf(userId), attempt, targetState == null ? "" : targetState,
                restoreStock ? "1" : "0", String.valueOf(stateTtlSeconds(activityId)),
                String.valueOf(processedTtlSeconds()));
        return result == null ? 0 : result.intValue();
    }

    public void alignStock(long activityId, long skuId, int stock) {
        redis.opsForValue().set(keys.stockKey(activityId, skuId), String.valueOf(stock));
    }

    private long processedTtlSeconds() {
        return Math.max(1, properties.getState().getRetentionHours()) * 3600L;
    }

    /**
     * state 是 key 级 TTL：活动进行中必须至少保留到 end + retention。
     * 活动快照不可用时退化为 retention，避免因为 Redis 异常阻断终态写入。
     */
    private long stateTtlSeconds(long activityId) {
        long retention = processedTtlSeconds();
        try {
            return activityGuard.getWindow(activityId)
                    .map(window -> {
                        long remaining = Math.max(0,
                                window.endMillis() - System.currentTimeMillis()) / 1000L;
                        return Math.max(60L, remaining + retention);
                    })
                    .orElse(retention);
        } catch (RuntimeException e) {
            return retention;
        }
    }

    private static <T> DefaultRedisScript<T> loadScript(String path, Class<T> resultType) {
        try (InputStream in = new ClassPathResource(path).getInputStream()) {
            DefaultRedisScript<T> script = new DefaultRedisScript<>();
            script.setScriptText(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            script.setResultType(resultType);
            return script;
        } catch (IOException e) {
            throw new IllegalStateException("failed to load lua script: " + path, e);
        }
    }
}
