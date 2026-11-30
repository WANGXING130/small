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
 * 轻量 Redis 分布式锁：
 * - key 粒度由调用方控制（当前为 aid + skuId + userId）；
 * - SET NX PX 加锁；
 * - Lua 校验 token 后删除，避免误释放；
 * - 只作为减少重复 DB 事务的优化，DB 条件更新与唯一键仍是最终正确性保证。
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
        long waitMillis = Math.max(0, properties.getLock().getWaitMillis());
        long leaseMillis = Math.max(100, properties.getLock().getLeaseMillis());
        long retryInterval = Math.max(1, properties.getLock().getRetryIntervalMillis());
        long deadline = System.currentTimeMillis() + waitMillis;

        do {
            Boolean acquired = redis.opsForValue()
                    .setIfAbsent(key, token, Duration.ofMillis(leaseMillis));
            if (Boolean.TRUE.equals(acquired)) {
                return true;
            }
            if (System.currentTimeMillis() >= deadline) {
                break;
            }
            try {
                Thread.sleep(retryInterval);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        } while (System.currentTimeMillis() < deadline);

        return false;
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
