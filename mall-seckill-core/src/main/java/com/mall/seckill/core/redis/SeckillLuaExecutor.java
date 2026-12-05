package com.mall.seckill.core.redis;

import com.mall.seckill.core.properties.SeckillProperties;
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
    private final DefaultRedisScript<String> deductScript;
    private final DefaultRedisScript<Long> successScript;
    private final DefaultRedisScript<Long> failScript;
    private final DefaultRedisScript<Long> cancelScript;
    private final DefaultRedisScript<Long> refundScript;
    private final DefaultRedisScript<Long> repairScript;

    public SeckillLuaExecutor(StringRedisTemplate redis, SeckillKeyBuilder keys,
                              SeckillProperties properties) {
        this.redis = redis;
        this.keys = keys;
        this.properties = properties;
        this.deductScript = loadScript("lua/seckill_state_deduct.lua", String.class);
        this.successScript = loadScript("lua/seckill_state_success.lua", Long.class);
        this.failScript = loadScript("lua/seckill_state_fail.lua", Long.class);
        this.cancelScript = loadScript("lua/seckill_state_cancel.lua", Long.class);
        this.refundScript = loadScript("lua/seckill_state_refund.lua", Long.class);
        this.repairScript = loadScript("lua/seckill_state_repair.lua", Long.class);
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
                        keys.pendingKey(activityId, skuId),
                        keys.pendingRetryKey(activityId, skuId)),
                String.valueOf(userId), attempt, orderNo,
                String.valueOf(processedTtlSeconds()));
        return result != null && result == 1L;
    }

    public boolean markFailed(long activityId, long skuId, long userId, String attempt) {
        Long result = redis.execute(failScript,
                List.of(keys.stockKey(activityId, skuId),
                        keys.stateKey(activityId, skuId),
                        keys.processedKey(activityId, skuId),
                        keys.pendingKey(activityId, skuId),
                        keys.pendingRetryKey(activityId, skuId)),
                String.valueOf(userId), attempt,
                String.valueOf(processedTtlSeconds()));
        return result != null && result == 1L;
    }

    public boolean markCancelled(long activityId, long skuId, long userId, String attempt, String orderNo) {
        Long result = redis.execute(cancelScript,
                List.of(keys.stockKey(activityId, skuId),
                        keys.stateKey(activityId, skuId),
                        keys.processedKey(activityId, skuId),
                        keys.pendingKey(activityId, skuId),
                        keys.pendingRetryKey(activityId, skuId)),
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
                        keys.pendingKey(activityId, skuId),
                        keys.pendingRetryKey(activityId, skuId)),
                String.valueOf(userId), attempt == null ? "" : attempt, orderNo,
                String.valueOf(processedTtlSeconds()));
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
                        keys.pendingKey(activityId, skuId),
                        keys.pendingRetryKey(activityId, skuId)),
                String.valueOf(userId), attempt, targetState == null ? "" : targetState,
                restoreStock ? "1" : "0", String.valueOf(processedTtlSeconds()));
        return result == null ? 0 : result.intValue();
    }

    public void alignStock(long activityId, long skuId, int stock) {
        redis.opsForValue().set(keys.stockKey(activityId, skuId), String.valueOf(stock));
    }

    private long processedTtlSeconds() {
        return Math.max(1, properties.getState().getRetentionHours()) * 3600L;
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
