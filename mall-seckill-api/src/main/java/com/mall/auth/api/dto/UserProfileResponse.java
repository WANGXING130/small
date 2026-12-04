package com.mall.auth.api.dto;

public record UserProfileResponse(long userId, String username, String role) {
}
