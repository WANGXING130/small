package com.mall.seckill.service.auth;

import com.mall.auth.api.dto.LoginRequest;
import com.mall.auth.api.dto.LoginResponse;
import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.seckill.service.auth.repository.AppUserRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class AuthService {

    private final AppUserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    public AuthService(AppUserRepository userRepository,
                       PasswordEncoder passwordEncoder,
                       JwtService jwtService) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
    }

    public LoginResponse login(LoginRequest request) {
        AppUser user = userRepository.findByUsername(request.username().trim())
                .filter(value -> value.status() == 1)
                .orElseThrow(() -> new BizException(ErrorCode.SIGN_INVALID, "用户名或密码错误"));
        if (!passwordEncoder.matches(request.password(), user.passwordHash())) {
            throw new BizException(ErrorCode.SIGN_INVALID, "用户名或密码错误");
        }
        AuthUser authUser = new AuthUser(user.id(), user.username(), user.role());
        return new LoginResponse(jwtService.issue(authUser), "Bearer", jwtService.ttlSeconds(),
                user.id(), user.username(), user.role());
    }
}
