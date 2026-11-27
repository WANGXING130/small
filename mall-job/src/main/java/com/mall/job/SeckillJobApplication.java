package com.mall.job;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(scanBasePackages = "com.mall")
@EnableScheduling
public class SeckillJobApplication {

    public static void main(String[] args) {
        SpringApplication.run(SeckillJobApplication.class, args);
    }
}
