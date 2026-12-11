package com.mall.job;

import com.mall.payment.service.PaymentReconcileService;
import com.mall.seckill.core.service.SeckillCancelService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 装配冒烟：验证 job 的按需扫描切片能装配所有任务依赖的 service。
 */
@SpringBootTest(properties = {
        "spring.flyway.enabled=false",
        "seckill.attempt.startup-check=false",
        "seckill.mq.enabled=false",
        "seckill.job.mode=none"
})
class JobContextTest {

    @Autowired
    private JobTasks jobTasks;

    @Autowired
    private SeckillCancelService seckillCancelService;

    @Autowired
    private PaymentReconcileService paymentReconcileService;

    @Test
    void contextLoads() {
        assertThat(jobTasks).isNotNull();
        assertThat(seckillCancelService).isNotNull();
        assertThat(paymentReconcileService).isNotNull();
    }
}
