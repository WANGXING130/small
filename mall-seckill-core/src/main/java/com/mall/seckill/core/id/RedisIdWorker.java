package com.mall.seckill.core.id;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 基于 Redis INCR 的全局 ID：高 31 位为 epoch 秒，低 32 位为当天序列。
 *
 * <p>keyPrefix 只隔离 Redis 计数器，不参与 ID 本身；
 * 不同业务如果使用不同 keyPrefix，必须保留各自的字符串前缀（如 S/N/P/R），
 * 否则不同前缀可能返回相同的 long。计数器必须位于持久化、不淘汰的 Redis。</p>
 */
@Component
public class RedisIdWorker {

    private static final long BEGIN_TIMESTAMP = 1640995200L; // 2022-01-01T00:00:00Z
    private static final int COUNT_BITS = 32;
    private static final long COUNT_MASK = (1L << COUNT_BITS) - 1;
    private static final long MAX_TIMESTAMP = (1L << (63 - COUNT_BITS)) - 1;
    private static final long COUNTER_TTL_SECONDS = 2L * 24 * 3600;
    private static final DateTimeFormatter DAY = DateTimeFormatter.BASIC_ISO_DATE;

    /**
     * INCR 与首建 TTL 放在同一个 Lua 中，避免计数器 key 无限增长；
     * 已有 TTL 时不重复刷新，防止活跃当天被意外延长/缩短。
     */
    private static final DefaultRedisScript<Long> INCR_WITH_TTL = new DefaultRedisScript<>(
            "local c = redis.call('INCR', KEYS[1]) "
                    + "if redis.call('TTL', KEYS[1]) < 0 then "
                    + "  redis.call('EXPIRE', KEYS[1], ARGV[1]) "
                    + "end "
                    + "return c",
            Long.class);

    private final StringRedisTemplate redis;
    private final Clock clock;

    public RedisIdWorker(StringRedisTemplate redis, Clock clock) {
        this.redis = redis;
        this.clock = clock;
    }

    public long nextId(String keyPrefix) {
        Instant now = clock.instant();
        long timeStamp = now.getEpochSecond() - BEGIN_TIMESTAMP;
        if (timeStamp < 0 || timeStamp > MAX_TIMESTAMP) {
            throw new IllegalStateException("clock out of redis id range: " + now);
        }

        String date = now.atZone(ZoneOffset.UTC).toLocalDate().format(DAY);
        String key = "icr:" + keyPrefix + ":" + date;
        Long count = redis.execute(INCR_WITH_TTL, List.of(key),
                String.valueOf(COUNTER_TTL_SECONDS));
        if (count == null || count <= 0 || count > COUNT_MASK) {
            throw new IllegalStateException("invalid redis id sequence: " + key + "=" + count);
        }
        return (timeStamp << COUNT_BITS) | count;
    }
}
