package com.mall.seckill.service.auth;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtServiceTest {

    private final JwtService jwtService =
            new JwtService("01234567890123456789012345678901", 3600);

    @Test
    void shouldIssueAndParseToken() {
        String token = jwtService.issue(new AuthUser(7L, "demo", "USER"));

        AuthUser user = jwtService.parse(token);

        assertThat(user.id()).isEqualTo(7L);
        assertThat(user.username()).isEqualTo("demo");
        assertThat(user.role()).isEqualTo("USER");
    }

    @Test
    void shouldRejectTamperedToken() {
        String token = jwtService.issue(new AuthUser(7L, "demo", "ADMIN"));

        assertThatThrownBy(() -> jwtService.parse(token + "x"))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void shouldRejectShortSecret() {
        assertThatThrownBy(() -> new JwtService("short", 3600))
                .isInstanceOf(IllegalStateException.class);
    }
}
