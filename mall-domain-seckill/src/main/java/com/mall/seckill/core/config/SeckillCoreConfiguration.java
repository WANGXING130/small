package com.mall.seckill.core.config;

import com.mall.seckill.core.properties.SeckillProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

/**
 * seckill 核心装配入口：状态机、Lua、锁、仓储、消息与领域服务。
 */
@Configuration
@EnableConfigurationProperties(SeckillProperties.class)
@ComponentScan({
        "com.mall.seckill.core.mq",
        "com.mall.seckill.core.redis",
        "com.mall.seckill.core.repository",
        "com.mall.seckill.core.service"
})
public class SeckillCoreConfiguration {
}
