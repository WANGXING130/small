package com.mall.seckill.service.auth.controller;

import com.mall.auth.api.dto.LoginRequest;
import com.mall.auth.api.dto.LoginResponse;
import com.mall.auth.api.dto.UserProfileResponse;
import com.mall.common.api.Result;
import com.mall.seckill.service.auth.AuthService;
import com.mall.seckill.service.auth.AuthUser;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/login")
    public Result<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
        return Result.ok(authService.login(request));
    }

    @GetMapping("/me")
    public Result<UserProfileResponse> me(@AuthenticationPrincipal AuthUser user) {
        return Result.ok(new UserProfileResponse(user.id(), user.username(), user.role()));
    }
}
