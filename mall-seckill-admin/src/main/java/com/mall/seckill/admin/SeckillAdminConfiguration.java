package com.mall.seckill.admin;

import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;

/**
 * 管理端装配入口：活动创建、预热与库存回收。
 */
@Configuration
@ComponentScan(basePackages = "com.mall.seckill.admin",
        excludeFilters = @ComponentScan.Filter(
                type = FilterType.ASSIGNABLE_TYPE, classes = SeckillAdminConfiguration.class))
public class SeckillAdminConfiguration {
}
