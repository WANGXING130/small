package com.mall.seckill.service.auth;

public record AppUser(long id, String username, String passwordHash, String role, int status) {
}
