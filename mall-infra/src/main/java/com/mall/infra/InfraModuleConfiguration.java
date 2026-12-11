package com.mall.infra;

import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

/**
 * infra 模块装配入口：Clock、RedisIdWorker 与共享配置属性。
 */
@Configuration
@ComponentScan({"com.mall.infra.config", "com.mall.infra.id"})
public class InfraModuleConfiguration {
}
