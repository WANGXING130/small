package com.mall.seckill.service.auth;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Configuration;

/**
 * 登录用户 MyBatis mapper 装配。
 */
@Configuration
@MapperScan("com.mall.seckill.service.auth.repository.mapper")
public class AuthConfiguration {
}
