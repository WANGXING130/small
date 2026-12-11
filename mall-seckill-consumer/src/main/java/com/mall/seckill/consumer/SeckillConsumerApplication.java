package com.mall.seckill.consumer;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication(scanBasePackages = {
        "com.mall.infra",
        "com.mall.trade",
        "com.mall.seckill.core",
        "com.mall.seckill.consumer",
        "com.mall.close.service",
        "com.mall.close.repository"
})
public class SeckillConsumerApplication {

    public static void main(String[] args) {
        SpringApplication.run(SeckillConsumerApplication.class, args);
    }
}
