package com.mall.infra.config;

import org.mybatis.spring.boot.autoconfigure.ConfigurationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MyBatis 共享映射配置：
 * - 列名下划线转驼峰（attempt_id -> attemptId）；
 * - record 实体按构造器参数名自动映射。
 */
@Configuration
public class MyBatisConfiguration {

    @Bean
    ConfigurationCustomizer mallMyBatisConfigurationCustomizer() {
        return configuration -> {
            configuration.setMapUnderscoreToCamelCase(true);
            configuration.setArgNameBasedConstructorAutoMapping(true);
        };
    }
}
