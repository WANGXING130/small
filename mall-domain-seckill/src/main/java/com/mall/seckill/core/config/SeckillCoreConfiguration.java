package com.mall.seckill.core.config;

import com.mall.seckill.core.properties.SeckillProperties;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

/**
 * seckill 基础装配：状态机、Lua、锁、仓储与共享服务。
 * 消息/API/消费/关单/退款/Job/启动检查按应用角色由独立配置导入。
 */
@Configuration
@EnableConfigurationProperties(SeckillProperties.class)
@MapperScan("com.mall.seckill.core.repository.mapper")
@ComponentScan({
        "com.mall.seckill.core.message",
        "com.mall.seckill.core.redis",
        "com.mall.seckill.core.repository",
        "com.mall.seckill.core.service.base"
})
public class SeckillCoreConfiguration {
}
