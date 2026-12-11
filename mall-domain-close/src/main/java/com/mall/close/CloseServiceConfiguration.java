package com.mall.close;

import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

/**
 * 关单分发装配：按 bizType 选择普通/秒杀关单。
 */
@Configuration
@ComponentScan("com.mall.close.service")
public class CloseServiceConfiguration {
}
