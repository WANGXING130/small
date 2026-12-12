package com.mall.payment;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

/**
 * payment 模块装配入口：支付、退款与对账；MyBatis mapper 仅限 repository 层。
 */
@Configuration
@ComponentScan({"com.mall.payment.service", "com.mall.payment.repository"})
@MapperScan("com.mall.payment.repository.mapper")
public class PaymentModuleConfiguration {
}
