package com.mall.close;

import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

/**
 * 关单消息装配：延迟消息发布与事务提交后事件监听。
 * service 只需本配置；consumer 还需 service/repository 配置。
 */
@Configuration
@ComponentScan("com.mall.close.mq")
public class CloseMqConfiguration {
}
