package com.mall.close;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

/**
 * 关单死信记录装配；MyBatis mapper 仅限 repository 层。
 */
@Configuration
@ComponentScan("com.mall.close.repository")
@MapperScan("com.mall.close.repository.mapper")
public class CloseRepositoryConfiguration {
}
