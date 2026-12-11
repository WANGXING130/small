package com.mall.payment;

import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

/**
 * payment 模块装配入口：支付、退款与对账。
 */
@Configuration
@ComponentScan({"com.mall.payment.service", "com.mall.payment.repository"})
public class PaymentModuleConfiguration {
}
