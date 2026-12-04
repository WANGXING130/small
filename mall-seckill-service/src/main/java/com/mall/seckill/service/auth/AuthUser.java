package com.mall.seckill.service.auth;

/**
 * 认证后的当前用户，作为 Spring Security principal。
 */
public record AuthUser(long id, String username, String role) {
}
