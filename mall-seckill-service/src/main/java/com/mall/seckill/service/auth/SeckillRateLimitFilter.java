package com.mall.seckill.service.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall.common.api.Result;
import com.mall.common.error.ErrorCode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Set;

/**
 * 秒杀入口按用户做固定窗口限流：Redis INCR + EXPIRE，失败时 fail-open，
 * 不因为限流组件故障阻断正常秒杀。
 */
@Component
public class SeckillRateLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(SeckillRateLimitFilter.class);
    private static final Set<String> LIMITED_PATHS = Set.of(
            "/api/v1/seckill/token",
            "/api/v1/seckill/orders");

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final boolean enabled;
    private final int permitsPerSecond;

    public SeckillRateLimitFilter(StringRedisTemplate redis,
                                  ObjectMapper objectMapper,
                                  @Value("${seckill.rate-limit.enabled:true}") boolean enabled,
                                  @Value("${seckill.rate-limit.permits-per-second:50}") int permitsPerSecond) {
        this.redis = redis;
        this.objectMapper = objectMapper;
        this.enabled = enabled;
        this.permitsPerSecond = Math.max(1, permitsPerSecond);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !enabled
                || !"POST".equalsIgnoreCase(request.getMethod())
                || !LIMITED_PATHS.contains(request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof AuthUser user) {
            long second = System.currentTimeMillis() / 1000;
            String key = "rate:seckill:" + user.id() + ":" + request.getRequestURI() + ":" + second;
            try {
                Long count = redis.opsForValue().increment(key);
                if (count != null && count == 1L) {
                    redis.expire(key, Duration.ofSeconds(2));
                }
                if (count != null && count > permitsPerSecond) {
                    response.setStatus(ErrorCode.REQUEST_TOO_FREQUENT.getHttpStatus());
                    response.setCharacterEncoding(StandardCharsets.UTF_8.name());
                    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                    objectMapper.writeValue(response.getWriter(),
                            Result.fail(ErrorCode.REQUEST_TOO_FREQUENT));
                    return;
                }
            } catch (RuntimeException e) {
                // 限流组件故障不阻断业务，最多退化为不限流
                log.warn("seckill rate limit check failed, fail-open. userId={}", user.id(), e);
            }
        }
        filterChain.doFilter(request, response);
    }
}
