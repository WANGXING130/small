package com.mall.seckill.core.config;

import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

/**
 * 秒杀 API 侧服务：令牌签发与下单入口。
 */
@Configuration
@ComponentScan("com.mall.seckill.core.service.api")
public class SeckillApiConfiguration {
}
