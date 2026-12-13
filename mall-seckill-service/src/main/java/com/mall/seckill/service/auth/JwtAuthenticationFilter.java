package com.mall.seckill.service.auth;

import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Set;

/**
 * 认证入口，支持两种可信来源：
 * <ol>
 *   <li>网关透传身份头（{@code trust-gateway-headers=true} 且内部 token 匹配）；</li>
 *   <li>兜底的 Bearer JWT（直连单体、gateway 回滚或本地脚本）。</li>
 * </ol>
 *
 * <p>身份头优先；网关会剥离客户端伪造的同名头。开启信任时必须配置
 * {@code seckill.auth.gateway-token}，否则服务启动失败，避免端口暴露时被伪造。</p>
 *
 * <p>未登录/无权限的响应由 SecurityConfig 的 entry point / access denied handler 统一输出。</p>
 */
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    public static final String USER_ID_HEADER = "X-User-Id";
    public static final String USERNAME_HEADER = "X-Username";
    public static final String ROLE_HEADER = "X-Role";
    public static final String GATEWAY_TOKEN_HEADER = "X-Gateway-Token";

    private static final String BEARER_PREFIX = "Bearer ";
    private static final Set<String> GATEWAY_ROLES = Set.of("USER", "ADMIN");
    private static final int MAX_USERNAME_LENGTH = 64;
    private static final Logger log = LoggerFactory.getLogger(JwtAuthenticationFilter.class);

    private final JwtService jwtService;
    private final boolean trustGatewayHeaders;
    private final byte[] gatewayToken;

    public JwtAuthenticationFilter(
            JwtService jwtService,
            @Value("${seckill.auth.trust-gateway-headers:false}") boolean trustGatewayHeaders,
            @Value("${seckill.auth.gateway-token:}") String gatewayToken) {
        this.jwtService = jwtService;
        this.trustGatewayHeaders = trustGatewayHeaders;
        if (trustGatewayHeaders) {
            if (gatewayToken == null || gatewayToken.isBlank()) {
                throw new IllegalStateException("seckill.auth.gateway-token is required when "
                        + "seckill.auth.trust-gateway-headers=true");
            }
            this.gatewayToken = gatewayToken.getBytes(StandardCharsets.UTF_8);
        } else {
            this.gatewayToken = null;
        }
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        if (SecurityContextHolder.getContext().getAuthentication() == null) {
            AuthUser user = resolveGatewayUser(request);
            if (user != null) {
                log.debug("authenticated from gateway headers. userId={}, role={}",
                        user.id(), user.role());
                authenticate(user);
            } else {
                user = resolveJwtUser(request);
                if (user != null) {
                    log.debug("authenticated from jwt. userId={}, role={}", user.id(), user.role());
                    authenticate(user);
                }
            }
        }
        filterChain.doFilter(request, response);
    }

    private AuthUser resolveGatewayUser(HttpServletRequest request) {
        if (!trustGatewayHeaders) {
            return null;
        }
        String providedToken = request.getHeader(GATEWAY_TOKEN_HEADER);
        if (providedToken == null || !MessageDigest.isEqual(gatewayToken,
                providedToken.getBytes(StandardCharsets.UTF_8))) {
            return null;
        }
        String userId = request.getHeader(USER_ID_HEADER);
        String username = request.getHeader(USERNAME_HEADER);
        String role = request.getHeader(ROLE_HEADER);
        if (userId == null || username == null || role == null
                || username.isBlank() || username.length() > MAX_USERNAME_LENGTH
                || !GATEWAY_ROLES.contains(role)) {
            return null;
        }
        try {
            long parsedUserId = Long.parseLong(userId.trim());
            return parsedUserId > 0 ? new AuthUser(parsedUserId, username, role) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private AuthUser resolveJwtUser(HttpServletRequest request) {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header == null || !header.startsWith(BEARER_PREFIX)) {
            return null;
        }
        try {
            return jwtService.parse(header.substring(BEARER_PREFIX.length()));
        } catch (JwtException | IllegalArgumentException e) {
            return null;
        }
    }

    private static void authenticate(AuthUser user) {
        var authentication = new UsernamePasswordAuthenticationToken(
                user, null, List.of(new SimpleGrantedAuthority("ROLE_" + user.role())));
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }
}
