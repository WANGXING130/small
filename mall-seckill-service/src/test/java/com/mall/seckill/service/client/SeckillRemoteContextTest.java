package com.mall.seckill.service.client;

import com.mall.close.api.port.SeckillOrderClosePort;
import com.mall.payment.api.port.PayableOrderPort;
import com.mall.payment.service.PaymentService;
import com.mall.seckill.api.port.SeckillOrderQueryPort;
import com.mall.seckill.api.port.SeckillRefundStatePort;
import com.mall.seckill.core.service.base.SeckillOrderPaymentAdapter;
import com.mall.seckill.core.service.refund.SeckillRefundStateService;
import com.mall.seckill.remote.HttpSeckillOrderCloseAdapter;
import com.mall.seckill.remote.HttpSeckillOrderPaymentAdapter;
import com.mall.seckill.remote.HttpSeckillOrderQueryAdapter;
import com.mall.seckill.remote.HttpSeckillRefundStateAdapter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 远程端口装配冒烟：seckill.remote.enabled=true 时 payment/close 端口切换到 HTTP 适配器，
 * 本地秒杀实现不再注册为端口 bean。
 */
@SpringBootTest(properties = {
        "spring.flyway.enabled=false",
        "seckill.mq.enabled=false",
        "seckill.close.mq-enabled=false",
        "seckill.attempt.startup-check=false",
        "seckill.auth.jwt-secret=test-secret-0123456789abcdef0123456789abcdef",
        "seckill.internal.token=test-internal-token",
        "seckill.remote.enabled=true",
        "seckill.remote.base-url=http://localhost:65535"
})
class SeckillRemoteContextTest {

    @Autowired
    private ApplicationContext context;

    @Autowired
    private PaymentService paymentService;

    @Test
    void remoteEnabledShouldSwitchPaymentAndClosePortsToHttpAdapters() {
        assertThat(paymentService).isNotNull();

        Map<String, PayableOrderPort> payablePorts = context.getBeansOfType(PayableOrderPort.class);
        assertThat(payablePorts.values())
                .extracting(port -> port.getClass().getSimpleName())
                .contains("HttpSeckillOrderPaymentAdapter")
                .doesNotContain("SeckillOrderPaymentAdapter");

        assertThat(context.getBean(SeckillOrderClosePort.class))
                .isInstanceOf(HttpSeckillOrderCloseAdapter.class);
        assertThat(context.getBean(SeckillOrderQueryPort.class))
                .isInstanceOf(HttpSeckillOrderQueryAdapter.class);
        assertThat(context.getBean(SeckillRefundStatePort.class))
                .isInstanceOf(HttpSeckillRefundStateAdapter.class);
        assertThat(context.getBeanProvider(SeckillOrderPaymentAdapter.class).getIfAvailable())
                .isNull();
        // 本地具体服务仍保留给单体 job/回滚场景，不作为 payment 的默认端口 bean
        assertThat(context.getBean(SeckillRefundStateService.class)).isNotNull();
    }
}
