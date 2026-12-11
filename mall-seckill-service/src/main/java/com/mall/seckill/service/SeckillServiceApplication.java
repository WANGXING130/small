package com.mall.seckill.service;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;

@SpringBootApplication(scanBasePackages = {
        "com.mall.infra",
        "com.mall.trade",
        "com.mall.payment",
        "com.mall.close.mq",
        "com.mall.seckill.core",
        "com.mall.seckill.admin",
        "com.mall.seckill.service"
}, exclude = UserDetailsServiceAutoConfiguration.class)
public class SeckillServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(SeckillServiceApplication.class, args);
    }
}
