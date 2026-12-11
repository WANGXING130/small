package com.mall.infra.config;

import com.mall.infra.properties.CloseProperties;
import com.mall.infra.properties.JobProperties;
import com.mall.infra.properties.OrderProperties;
import com.mall.infra.properties.PaymentProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * 共享配置注册：订单/关单/支付/Job。
 * seckill 专属配置仍由 SeckillCoreConfiguration 注册。
 */
@Configuration
@EnableConfigurationProperties({
        OrderProperties.class,
        CloseProperties.class,
        PaymentProperties.class,
        JobProperties.class
})
public class InfraPropertiesConfiguration {
}
