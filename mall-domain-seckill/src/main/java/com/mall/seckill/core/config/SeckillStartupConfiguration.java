package com.mall.seckill.core.config;

import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

/**
 * attempt 表启动检查：Flyway 关闭的 consumer/job 启动时确认表结构。
 */
@Configuration
@ComponentScan("com.mall.seckill.core.service.startup")
public class SeckillStartupConfiguration {
}
