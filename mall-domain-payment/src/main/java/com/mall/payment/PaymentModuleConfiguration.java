package com.mall.payment;

import org.mybatis.spring.annotation.MapperScan;
import org.mybatis.spring.boot.autoconfigure.ConfigurationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

/**
 * payment 模块装配入口：支付、退款与对账；MyBatis mapper 仅限 repository 层。
 */
@Configuration
@ComponentScan({"com.mall.payment.service", "com.mall.payment.repository"})
@MapperScan("com.mall.payment.repository.mapper")
public class PaymentModuleConfiguration {

    /**
     * record 实体用参数名构造映射；列名下划线转驼峰（paid_at -> paidAt）。
     */
    @Bean
    ConfigurationCustomizer paymentMyBatisConfigurationCustomizer() {
        return configuration -> {
            configuration.setMapUnderscoreToCamelCase(true);
            configuration.setArgNameBasedConstructorAutoMapping(true);
        };
    }
}
