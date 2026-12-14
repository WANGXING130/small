package com.mall.trade.entity;

/**
 * 秒杀划拨预约状态（中止墓碑）。
 *
 * <p>status: 1 已占用/已划拨；2 已中止。reserve 与 abort 都先锁该行，
 * 避免 abort 之后仍出现慢请求的 late reserve。</p>
 */
public record SeckillAllocationReservation(long activityId, int status, int version) {

    public static final int STATUS_RESERVED = 1;
    public static final int STATUS_ABORTED = 2;
}
