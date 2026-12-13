package com.mall.close.outbox;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

/**
 * outbox writer/relay 装配；仅需要写 outbox 的应用（service/job）导入。
 */
@Configuration
@ComponentScan({"com.mall.close.outbox", "com.mall.close.repository"})
@MapperScan("com.mall.close.repository.mapper")
public class CloseOutboxConfiguration {
}
