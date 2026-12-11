package com.mall.seckill.core.config;

import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

/**
 * 秒杀建单消息发布装配：仅 API 侧需要投递 SECKILL_ORDER_CREATE。
 */
@Configuration
@ComponentScan("com.mall.seckill.core.mq")
public class SeckillMqConfiguration {
}
