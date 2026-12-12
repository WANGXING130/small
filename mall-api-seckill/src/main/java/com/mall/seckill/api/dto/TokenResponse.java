package com.mall.seckill.api.dto;

public record TokenResponse(String token, long expireAt) {
}
