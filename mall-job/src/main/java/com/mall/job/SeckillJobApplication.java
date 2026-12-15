package com.mall.job;

import com.mall.close.CloseMqConfiguration;
import com.mall.close.outbox.CloseOutboxConfiguration;
import com.mall.infra.InfraModuleConfiguration;
import com.mall.payment.PaymentModuleConfiguration;
import com.mall.seckill.admin.SeckillAdminConfiguration;
import com.mall.seckill.core.config.SeckillCloseConfiguration;
import com.mall.seckill.core.config.SeckillCoreConfiguration;
import com.mall.seckill.core.config.SeckillJobConfiguration;
import com.mall.seckill.core.config.SeckillRefundConfiguration;
import com.mall.seckill.core.config.SeckillStartupConfiguration;
import com.mall.seckill.remote.SeckillRemoteClientConfiguration;
import com.mall.trade.TradeModuleConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(scanBasePackages = "com.mall.job")
@EnableScheduling
@Import({
        InfraModuleConfiguration.class,
        TradeModuleConfiguration.class,
        PaymentModuleConfiguration.class,
        CloseMqConfiguration.class,
        CloseOutboxConfiguration.class,
        SeckillCoreConfiguration.class,
        SeckillCloseConfiguration.class,
        SeckillRefundConfiguration.class,
        SeckillJobConfiguration.class,
        SeckillStartupConfiguration.class,
        SeckillRemoteClientConfiguration.class,
        SeckillAdminConfiguration.class
})
public class SeckillJobApplication {

    public static void main(String[] args) {
        SpringApplication.run(SeckillJobApplication.class, args);
    }
}
