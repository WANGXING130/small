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
 * DCL 版状态机 Lua 执行器：state 只存状态，processed Set 记录 attempt。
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

    public SeckillLuaExecutor(StringRedisTemplate redis, SeckillKeyBuilder keys,
                              SeckillProperties properties) {
        this.redis = redis;
        this.keys = keys;
        this.properties = properties;
        this.deductScript = loadScript("lua/seckill_state_deduct.lua", String.class);
        this.successScript = loadScript("lua/seckill_state_success.lua", Long.class);
        this.failScript = loadScript("lua/seckill_state_fail.lua", Long.class);
        this.cancelScript = loadScript("lua/seckill_state_cancel.lua", Long.class);
    }

    public String deduct(long activityId, long skuId, long userId, String attempt,
                         long ttlSeconds, boolean allowRetryCancelled) {
        String result = redis.execute(deductScript,
                List.of(keys.stockKey(activityId, skuId), keys.stateKey(activityId, skuId)),
                String.valueOf(userId),
                attempt,
                String.valueOf(ttlSeconds),
                allowRetryCancelled ? "1" : "0");
        if (result == null) {
            throw new IllegalStateException("Redis Lua deduct returned null");
        }
        return result;
    }

    public boolean markSuccess(long activityId, long skuId, long userId, String attempt, String orderNo) {
        Long result = redis.execute(successScript,
                List.of(keys.stateKey(activityId, skuId), keys.processedKey(activityId, skuId)),
                String.valueOf(userId), attempt, orderNo,
                String.valueOf(processedTtlSeconds()));
        return result != null && result == 1L;
    }

    public boolean markFailed(long activityId, long skuId, long userId, String attempt) {
        Long result = redis.execute(failScript,
                List.of(keys.stockKey(activityId, skuId),
                        keys.stateKey(activityId, skuId),
                        keys.processedKey(activityId, skuId)),
                String.valueOf(userId), attempt,
                String.valueOf(processedTtlSeconds()));
        return result != null && result == 1L;
    }

    public boolean markCancelled(long activityId, long skuId, long userId, String attempt, String orderNo) {
        Long result = redis.execute(cancelScript,
                List.of(keys.stockKey(activityId, skuId),
                        keys.stateKey(activityId, skuId),
                        keys.processedKey(activityId, skuId)),
                String.valueOf(userId), attempt, orderNo,
                String.valueOf(processedTtlSeconds()));
        return result != null && result == 1L;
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
