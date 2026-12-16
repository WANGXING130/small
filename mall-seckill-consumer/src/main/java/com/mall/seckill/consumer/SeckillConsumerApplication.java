package com.mall.seckill.consumer;

import com.mall.close.CloseMqConfiguration;
import com.mall.commerce.remote.CommerceRemoteClientConfiguration;
import com.mall.close.CloseRepositoryConfiguration;
import com.mall.close.CloseServiceConfiguration;
import com.mall.close.outbox.CloseOutboxConfiguration;
import com.mall.infra.InfraModuleConfiguration;
import com.mall.seckill.core.config.SeckillCloseConfiguration;
import com.mall.seckill.core.config.SeckillCoreConfiguration;
import com.mall.seckill.core.config.SeckillOrderConfiguration;
import com.mall.seckill.core.config.SeckillStartupConfiguration;
import com.mall.trade.TradeModuleConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

@SpringBootApplication(scanBasePackages = "com.mall.seckill.consumer")
@Import({
        InfraModuleConfiguration.class,
        TradeModuleConfiguration.class,
        SeckillCoreConfiguration.class,
        SeckillOrderConfiguration.class,
        SeckillCloseConfiguration.class,
        SeckillStartupConfiguration.class,
        CloseMqConfiguration.class,
        CloseServiceConfiguration.class,
        CloseRepositoryConfiguration.class,
        CloseOutboxConfiguration.class,
        CommerceRemoteClientConfiguration.class
})
public class SeckillConsumerApplication {

    public static void main(String[] args) {
        SpringApplication.run(SeckillConsumerApplication.class, args);
    }
}
