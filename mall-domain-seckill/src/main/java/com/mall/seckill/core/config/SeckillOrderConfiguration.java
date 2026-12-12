package com.mall.seckill.core.config;

import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

/**
 * 秒杀建单消费侧服务：消息处理与建单事务。
 */
@Configuration
@ComponentScan("com.mall.seckill.core.service.order")
public class SeckillOrderConfiguration {
}
