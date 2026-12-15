package com.mall.seckill.remote;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * 远程秒杀内部 API 适配器装配；由 mall-seckill-service 与 mall-job 共同导入。
 */
@Configuration
@ConditionalOnProperty(prefix = "seckill.remote", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(SeckillRemoteProperties.class)
public class SeckillRemoteClientConfiguration {

    @Bean
    public SeckillInternalClient seckillInternalClient(
            ObjectMapper objectMapper,
            SeckillRemoteProperties properties,
            @Value("${seckill.internal.token:}") String internalToken) {
        return new SeckillInternalClient(objectMapper, properties, internalToken);
    }

    @Bean
    public HttpSeckillOrderPaymentAdapter httpSeckillOrderPaymentAdapter(
            SeckillInternalClient client) {
        return new HttpSeckillOrderPaymentAdapter(client);
    }

    @Bean
    public HttpSeckillOrderQueryAdapter httpSeckillOrderQueryAdapter(
            SeckillInternalClient client) {
        return new HttpSeckillOrderQueryAdapter(client);
    }

    @Bean
    public HttpSeckillOrderCloseAdapter httpSeckillOrderCloseAdapter(
            SeckillInternalClient client) {
        return new HttpSeckillOrderCloseAdapter(client);
    }

    @Bean
    @Primary
    public HttpSeckillRefundStateAdapter httpSeckillRefundStateAdapter(
            SeckillInternalClient client) {
        return new HttpSeckillRefundStateAdapter(client);
    }
}
