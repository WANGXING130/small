package com.mall.trade;

import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

/**
 * trade 模块装配入口：普通下单、库存、关单与支付适配。
 */
@Configuration
@ComponentScan({"com.mall.trade.service", "com.mall.trade.repository"})
public class TradeModuleConfiguration {
}
