package com.mall.seckill.core.redis;

import com.mall.seckill.core.properties.SeckillProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;

/**
 * DCL 版轻量锁：单次 SET NX PX，不等待、不续期。
 * 拿不到锁由调用方直接放弃本次重复消息。
 */
@Component
public class RedisDistributedLock {

    private static final Logger log = LoggerFactory.getLogger(RedisDistributedLock.class);

    private static final DefaultRedisScript<Long> UNLOCK_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('GET', KEYS[1]) == ARGV[1] then "
                    + "return redis.call('DEL', KEYS[1]) else return 0 end",
            Long.class);

    private final StringRedisTemplate redis;
    private final SeckillProperties properties;

    public RedisDistributedLock(StringRedisTemplate redis, SeckillProperties properties) {
        this.redis = redis;
        this.properties = properties;
    }

    public boolean tryLock(String key, String token) {
        if (!properties.getLock().isEnabled()) {
            return true;
        }
        long leaseMillis = Math.max(100, properties.getLock().getLeaseMillis());
        Boolean acquired = redis.opsForValue()
                .setIfAbsent(key, token, Duration.ofMillis(leaseMillis));
        return Boolean.TRUE.equals(acquired);
    }

    public void unlock(String key, String token) {
        if (!properties.getLock().isEnabled()) {
            return;
        }
        try {
            redis.execute(UNLOCK_SCRIPT, List.of(key), token);
        } catch (RuntimeException e) {
            log.warn("failed to release seckill lock, key={}", key, e);
        }
    }
}
