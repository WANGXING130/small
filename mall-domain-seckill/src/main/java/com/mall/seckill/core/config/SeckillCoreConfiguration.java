package com.mall.seckill.core.config;

import com.mall.seckill.core.properties.SeckillProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(SeckillProperties.class)
public class SeckillCoreConfiguration {
}
