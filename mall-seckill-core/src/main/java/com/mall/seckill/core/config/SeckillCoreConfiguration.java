package com.mall.seckill.core.config;

import com.mall.seckill.core.properties.SeckillProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration
@EnableConfigurationProperties(SeckillProperties.class)
public class SeckillCoreConfiguration {

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
