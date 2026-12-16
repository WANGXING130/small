package com.mall.commerce.remote;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 远程 commerce 内部 API 适配器装配；由 mall-seckill-consumer 在 close 切流阶段导入。
 */
@Configuration
@ConditionalOnProperty(prefix = "commerce.remote", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(CommerceRemoteProperties.class)
public class CommerceRemoteClientConfiguration {

    @Bean
    public CommerceInternalClient commerceInternalClient(
            ObjectMapper objectMapper,
            CommerceRemoteProperties properties,
            @Value("${commerce.internal.token:}") String internalToken) {
        return new CommerceInternalClient(objectMapper, properties, internalToken);
    }

    @Bean
    public HttpNormalOrderCloseAdapter httpNormalOrderCloseAdapter(
            CommerceInternalClient client) {
        return new HttpNormalOrderCloseAdapter(client);
    }
}
