package com.mall.seckill.core.entity;

import java.time.LocalDateTime;

public record SeckillActivity(
        long id,
        String name,
        LocalDateTime startTime,
        LocalDateTime endTime,
        int status,
        int preheatStatus,
        int payTimeoutSeconds,
        boolean releaseQuotaOnCancel) {
}
