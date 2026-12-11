package com.mall.seckill.core.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/**
 * 本地同步发布模式：seckill.mq.enabled=false 时 LocalSeckillMessagePublisher
 * 需要建单处理器；生产 MQ 模式不创建该切片。
 */
@Configuration
@ConditionalOnProperty(prefix = "seckill.mq", name = "enabled",
        havingValue = "false", matchIfMissing = true)
@Import(SeckillOrderConfiguration.class)
public class SeckillLocalOrderConfiguration {
}
