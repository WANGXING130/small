package com.mall.seckill.core.service.api;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.seckill.api.dto.TokenResponse;
import com.mall.seckill.core.properties.SeckillProperties;
import com.mall.seckill.core.redis.SeckillKeyBuilder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SeckillTokenServiceTest {

    @Mock
    private StringRedisTemplate redis;
    @Mock
    private ValueOperations<String, String> valueOperations;

    private SeckillTokenService service;

    @BeforeEach
    void setUp() {
        SeckillProperties properties = new SeckillProperties();
        properties.getToken().setSecret("test-secret");
        properties.getToken().setTtlSeconds(60);
        Clock clock = Clock.fixed(Instant.parse("2026-11-26T00:00:00Z"), ZoneOffset.UTC);
        when(redis.opsForValue()).thenReturn(valueOperations);
        service = new SeckillTokenService(redis, new SeckillKeyBuilder(), properties, clock);
    }

    @Test
    void shouldIssueAndValidateToken() {
        TokenResponse token = service.issue(9L, 1001L, 2001L);

        verify(valueOperations).set(eq("seckill:token:{1001:2001}:9"), eq(token.token()),
                any(Duration.class));
        when(valueOperations.get("seckill:token:{1001:2001}:9")).thenReturn(token.token());

        assertThatCode(() -> service.validate(9L, 1001L, 2001L, token.token()))
                .doesNotThrowAnyException();
        assertThat(token.expireAt()).isEqualTo(Instant.parse("2026-11-26T00:01:00Z").toEpochMilli());
    }

    @Test
    void shouldRejectTamperedToken() {
        TokenResponse token = service.issue(9L, 1001L, 2001L);
        String tampered = token.token().substring(0, token.token().length() - 1) + "x";

        assertThatThrownBy(() -> service.validate(9L, 1001L, 2001L, tampered))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.TOKEN_INVALID));
    }

    @Test
    void shouldRejectTokenBoundToAnotherUser() {
        TokenResponse token = service.issue(9L, 1001L, 2001L);

        assertThatThrownBy(() -> service.validate(10L, 1001L, 2001L, token.token()))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.TOKEN_INVALID));
    }
}
