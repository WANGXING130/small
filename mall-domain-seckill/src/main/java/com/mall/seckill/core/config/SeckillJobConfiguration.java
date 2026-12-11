package com.mall.seckill.core.config;

import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

/**
 * 秒杀 Job 侧服务：pending 恢复、attempt 清理与交易对账。
 */
@Configuration
@ComponentScan("com.mall.seckill.core.service.job")
public class SeckillJobConfiguration {
}
