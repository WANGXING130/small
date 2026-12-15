package com.mall.job;

import com.mall.close.api.port.SeckillOrderClosePort;
import com.mall.payment.api.port.PayableOrderPort;
import com.mall.payment.service.PaymentOutboxRelayService;
import com.mall.payment.service.PaymentReconcileService;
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
 * job 远程装配冒烟：切流后 mall-job 的支付对账/outbox relay 也必须走 mall-seckill HTTP 端口，
 * 不能误用单体旧 seckill_order。
 */
@SpringBootTest(properties = {
        "spring.flyway.enabled=false",
        "seckill.attempt.startup-check=false",
        "seckill.mq.enabled=false",
        "seckill.close.mq-enabled=false",
        "seckill.job.mode=none",
        "seckill.remote.enabled=true",
        "seckill.remote.base-url=http://localhost:65535",
        "seckill.internal.token=test-token"
})
class JobRemoteContextTest {

    @Autowired
    private ApplicationContext context;

    @Test
    void remoteEnabledShouldWireJobPortsToHttpAdapters() {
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
        assertThat(context.getBean(SeckillRefundStateService.class)).isNotNull();
        assertThat(context.getBean(PaymentOutboxRelayService.class)).isNotNull();
        assertThat(context.getBean(PaymentReconcileService.class)).isNotNull();
    }
}
