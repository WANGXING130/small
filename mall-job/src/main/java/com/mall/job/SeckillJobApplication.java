package com.mall.job;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(scanBasePackages = {
        "com.mall.infra",
        "com.mall.job",
        "com.mall.trade",
        "com.mall.payment",
        "com.mall.seckill.core",
        "com.mall.seckill.admin"
})
@EnableScheduling
public class SeckillJobApplication {

    public static void main(String[] args) {
        SpringApplication.run(SeckillJobApplication.class, args);
    }
}
