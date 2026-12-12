package com.mall.close;

import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

/**
 * 关单死信记录装配。
 */
@Configuration
@ComponentScan("com.mall.close.repository")
public class CloseRepositoryConfiguration {
}
