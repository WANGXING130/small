package com.mall.seckill.service.auth;

import com.mall.auth.api.dto.LoginRequest;
import com.mall.auth.api.dto.LoginResponse;
import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.seckill.service.auth.repository.AppUserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private AppUserRepository userRepository;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private JwtService jwtService;

    private AuthService authService;

    @BeforeEach
    void setUp() {
        authService = new AuthService(userRepository, passwordEncoder, jwtService);
    }

    @Test
    void shouldLoginWithValidPassword() {
        when(userRepository.findByUsername("demo"))
                .thenReturn(Optional.of(new AppUser(1L, "demo", "hash", "USER", 1)));
        when(passwordEncoder.matches("demo123", "hash")).thenReturn(true);
        when(jwtService.issue(any(AuthUser.class))).thenReturn("token");
        when(jwtService.ttlSeconds()).thenReturn(3600L);

        LoginResponse response = authService.login(new LoginRequest("demo", "demo123"));

        assertThat(response.token()).isEqualTo("token");
        assertThat(response.userId()).isEqualTo(1L);
        assertThat(response.role()).isEqualTo("USER");
    }

    @Test
    void shouldRejectWrongPassword() {
        when(userRepository.findByUsername("demo"))
                .thenReturn(Optional.of(new AppUser(1L, "demo", "hash", "USER", 1)));
        when(passwordEncoder.matches("bad", "hash")).thenReturn(false);

        assertThatThrownBy(() -> authService.login(new LoginRequest("demo", "bad")))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SIGN_INVALID));
        verify(jwtService, never()).issue(any());
    }

    @Test
    void shouldRejectDisabledUser() {
        when(userRepository.findByUsername("demo"))
                .thenReturn(Optional.of(new AppUser(1L, "demo", "hash", "USER", 0)));

        assertThatThrownBy(() -> authService.login(new LoginRequest("demo", "demo123")))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SIGN_INVALID));
    }
}
