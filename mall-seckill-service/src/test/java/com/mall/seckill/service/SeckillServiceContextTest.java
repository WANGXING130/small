package com.mall.seckill.service;

import com.mall.close.mq.OrderCloseEventPublisher;
import com.mall.payment.service.PaymentService;
import com.mall.seckill.core.mq.SeckillMessagePublisher;
import com.mall.seckill.core.service.close.SeckillCancelService;
import com.mall.seckill.core.service.job.SeckillAttemptCleanupService;
import com.mall.seckill.core.service.job.SeckillPendingRecoveryService;
import com.mall.seckill.core.service.job.TradeReconcileService;
import com.mall.trade.service.NormalOrderService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 装配冒烟：验证 service 的按需扫描切片能完整装配 REST、支付、交易与关单事件链路。
 */
@SpringBootTest(properties = {
        "spring.flyway.enabled=false",
        "seckill.mq.enabled=false",
        "seckill.close.mq-enabled=false",
        "seckill.attempt.startup-check=false",
        "seckill.auth.jwt-secret=test-secret-0123456789abcdef0123456789abcdef"
})
class SeckillServiceContextTest {

    @Autowired
    private NormalOrderService normalOrderService;

    @Autowired
    private PaymentService paymentService;

    @Autowired
    private OrderCloseEventPublisher orderCloseEventPublisher;

    @Autowired
    private SeckillMessagePublisher seckillMessagePublisher;

    @Autowired
    private ApplicationContext context;

    @Test
    void contextLoads() {
        assertThat(normalOrderService).isNotNull();
        assertThat(paymentService).isNotNull();
        assertThat(orderCloseEventPublisher).isNotNull();
        assertThat(seckillMessagePublisher).isNotNull();

        assertThat(context.getBeanProvider(SeckillCancelService.class).getIfAvailable()).isNull();
        assertThat(context.getBeanProvider(SeckillPendingRecoveryService.class).getIfAvailable())
                .isNull();
        assertThat(context.getBeanProvider(SeckillAttemptCleanupService.class).getIfAvailable())
                .isNull();
        assertThat(context.getBeanProvider(TradeReconcileService.class).getIfAvailable()).isNull();
    }
}
