package com.mall.seckill.consumer;

import com.mall.close.api.port.NormalOrderClosePort;
import com.mall.commerce.remote.HttpNormalOrderCloseAdapter;
import com.mall.trade.service.NormalOrderCloseService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * commerce close 远程装配冒烟：commerce.remote.enabled=true 时
 * 普通订单关单端口切换到 HTTP 适配器，本地 NormalOrderCloseService 不再注册。
 */
@SpringBootTest(properties = {
        "spring.flyway.enabled=false",
        "seckill.mq.enabled=false",
        "seckill.mq.consumer-enabled=false",
        "seckill.close.mq-enabled=false",
        "seckill.attempt.startup-check=false",
        "commerce.remote.enabled=true",
        "commerce.remote.base-url=http://localhost:65535",
        "commerce.internal.token=test-token"
})
class CommerceRemoteContextTest {

    @Autowired
    private ApplicationContext context;

    @Test
    void remoteEnabledShouldSwitchNormalOrderClosePortToHttpAdapter() {
        assertThat(context.getBean(NormalOrderClosePort.class))
                .isInstanceOf(HttpNormalOrderCloseAdapter.class);
        assertThat(context.getBeanProvider(NormalOrderCloseService.class).getIfAvailable())
                .isNull();
    }
}
