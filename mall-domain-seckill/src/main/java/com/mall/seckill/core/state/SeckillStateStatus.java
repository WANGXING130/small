package com.mall.seckill.core.state;

/**
 * 单个用户在一个活动 SKU 上的状态。
 */
public enum SeckillStateStatus {
    PENDING,
    SUCCESS,
    FAILED,
    CANCELLED,
    REFUNDED
}
