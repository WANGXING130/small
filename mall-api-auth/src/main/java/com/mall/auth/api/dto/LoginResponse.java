package com.mall.auth.api.dto;

public record LoginResponse(
        String token,
        String tokenType,
        long expiresIn,
        long userId,
        String username,
        String role
) {
}
