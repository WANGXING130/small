package com.mall.trade;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

/**
 * trade 模块装配入口：普通下单、库存、关单与支付适配；MyBatis mapper 仅限 repository 层。
 */
@Configuration
@ComponentScan({"com.mall.trade.service", "com.mall.trade.repository"})
@MapperScan("com.mall.trade.repository.mapper")
public class TradeModuleConfiguration {
}
