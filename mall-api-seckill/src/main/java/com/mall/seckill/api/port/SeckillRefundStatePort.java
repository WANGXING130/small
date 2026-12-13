package com.mall.seckill.api.port;

/**
 * 秒杀退款 Redis 终态修复任务端口，由 seckill 域实现；payment 域只依赖本接口。
 */
public interface SeckillRefundStatePort {

    void schedule(String refundNo, String orderNo);
}
