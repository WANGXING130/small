package com.mall.job;

import com.mall.payment.service.PaymentReconcileService;
import com.mall.seckill.core.mq.SeckillMessagePublisher;
import com.mall.seckill.core.service.api.SeckillOrderApplicationService;
import com.mall.seckill.core.service.close.SeckillCancelService;
import com.mall.seckill.core.service.order.SeckillOrderMessageHandler;
import com.mall.seckill.core.service.refund.SeckillRefundStateService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 装配冒烟：job 需要关单/退款/恢复/对账服务，但不应创建 API 下单服务、
 * 建单消息处理器或秒杀建单消息生产者。
 */
@SpringBootTest(properties = {
        "spring.flyway.enabled=false",
        "seckill.attempt.startup-check=false",
        "seckill.mq.enabled=false",
        "seckill.close.mq-enabled=false",
        "seckill.job.mode=none"
})
class JobContextTest {

    @Autowired
    private ApplicationContext context;

    @Autowired
    private JobTasks jobTasks;

    @Autowired
    private SeckillCancelService seckillCancelService;

    @Autowired
    private SeckillRefundStateService seckillRefundStateService;

    @Autowired
    private PaymentReconcileService paymentReconcileService;

    @Test
    void contextLoadsWithJobSlice() {
        assertThat(jobTasks).isNotNull();
        assertThat(seckillCancelService).isNotNull();
        assertThat(seckillRefundStateService).isNotNull();
        assertThat(paymentReconcileService).isNotNull();

        assertThat(context.getBeanProvider(SeckillOrderApplicationService.class).getIfAvailable())
                .isNull();
        assertThat(context.getBeanProvider(SeckillOrderMessageHandler.class).getIfAvailable())
                .isNull();
        assertThat(context.getBeanProvider(SeckillMessagePublisher.class).getIfAvailable())
                .isNull();
    }
}
