package com.mall.seckill.core.config;

import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

/**
 * 秒杀关单服务：consumer 的延迟关单与 job 的超时关单共用。
 */
@Configuration
@ComponentScan("com.mall.seckill.core.service.close")
public class SeckillCloseConfiguration {
}
