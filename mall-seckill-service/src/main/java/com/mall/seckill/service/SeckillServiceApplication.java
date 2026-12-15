package com.mall.seckill.service;

import com.mall.close.CloseMqConfiguration;
import com.mall.close.outbox.CloseOutboxConfiguration;
import com.mall.infra.InfraModuleConfiguration;
import com.mall.payment.PaymentModuleConfiguration;
import com.mall.seckill.admin.SeckillAdminConfiguration;
import com.mall.seckill.core.config.SeckillApiConfiguration;
import com.mall.seckill.core.config.SeckillCoreConfiguration;
import com.mall.seckill.core.config.SeckillLocalOrderConfiguration;
import com.mall.seckill.core.config.SeckillMqConfiguration;
import com.mall.seckill.core.config.SeckillRefundConfiguration;
import com.mall.seckill.remote.SeckillRemoteClientConfiguration;
import com.mall.trade.TradeModuleConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.context.annotation.Import;

@SpringBootApplication(scanBasePackages = {
        "com.mall.seckill.service",
        "com.mall.trade.controller",
        "com.mall.payment.controller"
}, exclude = UserDetailsServiceAutoConfiguration.class)
@Import({
        InfraModuleConfiguration.class,
        TradeModuleConfiguration.class,
        PaymentModuleConfiguration.class,
        CloseMqConfiguration.class,
        CloseOutboxConfiguration.class,
        SeckillCoreConfiguration.class,
        SeckillMqConfiguration.class,
        SeckillApiConfiguration.class,
        SeckillLocalOrderConfiguration.class,
        SeckillRefundConfiguration.class,
        SeckillRemoteClientConfiguration.class,
        SeckillAdminConfiguration.class
})
public class SeckillServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(SeckillServiceApplication.class, args);
    }
}
