package com.mall.seckill.core.config;

import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

/**
 * 秒杀退款 Redis 终态服务：支付域退款后与 job 重试共用。
 */
@Configuration
@ComponentScan("com.mall.seckill.core.service.refund")
public class SeckillRefundConfiguration {
}
