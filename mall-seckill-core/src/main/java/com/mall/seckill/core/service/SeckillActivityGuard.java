package com.mall.seckill.core.service;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.seckill.core.redis.SeckillKeyBuilder;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.Optional;

/**
 * 活动窗口校验：依赖预热时写入的活动快照，避免每次下单查 DB。
 */
@Service
public class SeckillActivityGuard {

    private final StringRedisTemplate redis;
    private final SeckillKeyBuilder keys;

    public SeckillActivityGuard(StringRedisTemplate redis, SeckillKeyBuilder keys) {
        this.redis = redis;
        this.keys = keys;
    }

    public Optional<ActivityWindow> getWindow(long activityId) {
        Map<Object, Object> snapshot = redis.opsForHash().entries(keys.activityKey(activityId));
        if (snapshot == null || snapshot.isEmpty()) {
            return Optional.empty();
        }
        try {
            long start = Long.parseLong(String.valueOf(snapshot.get("start")));
            long end = Long.parseLong(String.valueOf(snapshot.get("end")));
            boolean releaseQuota = !"0".equals(String.valueOf(snapshot.getOrDefault("release_quota", "1")));
            return Optional.of(new ActivityWindow(start, end, releaseQuota));
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCode.ACTIVITY_NOT_READY, "活动快照数据损坏");
        }
    }

    public ActivityWindow requireOpen(long activityId) {
        ActivityWindow window = getWindow(activityId)
                .orElseThrow(() -> new BizException(ErrorCode.ACTIVITY_NOT_READY));
        long now = System.currentTimeMillis();
        if (now < window.startMillis()) {
            throw new BizException(ErrorCode.ACTIVITY_NOT_OPEN, "活动尚未开始");
        }
        if (now > window.endMillis()) {
            throw new BizException(ErrorCode.ACTIVITY_NOT_OPEN, "活动已结束");
        }
        return window;
    }

    public record ActivityWindow(long startMillis, long endMillis, boolean releaseQuota) {

        public boolean contains(long nowMillis) {
            return nowMillis >= startMillis && nowMillis <= endMillis;
        }
    }
}
