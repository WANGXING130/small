package com.mall.seckill.service.auth;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtAuthenticationFilterTest {

    private static final String JWT_SECRET = "dev-secret-change-me-please-32-bytes!!";
    private static final String GATEWAY_TOKEN = "test-gateway-internal-token-32-bytes";

    private final JwtService jwtService = new JwtService(JWT_SECRET, 3600);

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldAuthenticateFromTrustedGatewayHeaders() {
        JwtAuthenticationFilter filter = trustingFilter(GATEWAY_TOKEN);
        MockHttpServletRequest request = gatewayRequest(7L, "demo", "USER", GATEWAY_TOKEN);

        run(filter, request);

        assertThat(currentUser()).isEqualTo(new AuthUser(7L, "demo", "USER"));
    }

    @Test
    void shouldNotTrustGatewayHeadersWithoutInternalToken() {
        JwtAuthenticationFilter filter = trustingFilter(GATEWAY_TOKEN);

        run(filter, gatewayRequest(7L, "demo", "USER", null));

        assertThat(currentUser()).isNull();
    }

    @Test
    void shouldNotTrustGatewayHeadersWithWrongInternalToken() {
        JwtAuthenticationFilter filter = trustingFilter(GATEWAY_TOKEN);

        run(filter, gatewayRequest(7L, "demo", "USER", "wrong-token"));

        assertThat(currentUser()).isNull();
    }

    @Test
    void shouldIgnoreGatewayHeadersWhenTrustDisabled() {
        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwtService, false, "");

        run(filter, gatewayRequest(7L, "demo", "USER", GATEWAY_TOKEN));

        assertThat(currentUser()).isNull();
    }

    @Test
    void shouldRejectMalformedGatewayHeaders() {
        JwtAuthenticationFilter filter = trustingFilter(GATEWAY_TOKEN);

        MockHttpServletRequest badId = gatewayRequest(7L, "demo", "USER", GATEWAY_TOKEN);
        badId.removeHeader(JwtAuthenticationFilter.USER_ID_HEADER);
        badId.addHeader(JwtAuthenticationFilter.USER_ID_HEADER, "not-a-number");
        run(filter, badId);
        assertThat(currentUser()).isNull();

        SecurityContextHolder.clearContext();
        MockHttpServletRequest badRole = gatewayRequest(7L, "demo", "SUPERUSER", GATEWAY_TOKEN);
        run(filter, badRole);
        assertThat(currentUser()).isNull();
    }

    @Test
    void shouldPreferTrustedGatewayHeadersOverJwt() {
        JwtAuthenticationFilter filter = trustingFilter(GATEWAY_TOKEN);
        MockHttpServletRequest request = gatewayRequest(7L, "gateway-user", "USER", GATEWAY_TOKEN);
        request.addHeader("Authorization", "Bearer " + jwtService.issue(new AuthUser(1L, "jwt-user", "ADMIN")));

        run(filter, request);

        assertThat(currentUser()).isEqualTo(new AuthUser(7L, "gateway-user", "USER"));
    }

    @Test
    void shouldFallBackToJwtWhenGatewayHeadersAbsent() {
        JwtAuthenticationFilter filter = trustingFilter(GATEWAY_TOKEN);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/me");
        request.addHeader("Authorization", "Bearer " + jwtService.issue(new AuthUser(1L, "demo", "USER")));

        run(filter, request);

        assertThat(currentUser()).isEqualTo(new AuthUser(1L, "demo", "USER"));
    }

    @Test
    void shouldAuthenticateFromJwtWhenTrustDisabled() {
        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwtService, false, "");
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/me");
        request.addHeader("Authorization", "Bearer " + jwtService.issue(new AuthUser(1L, "demo", "USER")));

        run(filter, request);

        assertThat(currentUser()).isEqualTo(new AuthUser(1L, "demo", "USER"));
    }

    @Test
    void shouldFailFastWhenTrustEnabledWithoutGatewayToken() {
        assertThatThrownBy(() -> new JwtAuthenticationFilter(jwtService, true, ""))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("gateway-token");
    }

    private JwtAuthenticationFilter trustingFilter(String gatewayToken) {
        return new JwtAuthenticationFilter(jwtService, true, gatewayToken);
    }

    private static MockHttpServletRequest gatewayRequest(long userId, String username,
                                                         String role, String gatewayToken) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/me");
        request.addHeader(JwtAuthenticationFilter.USER_ID_HEADER, String.valueOf(userId));
        request.addHeader(JwtAuthenticationFilter.USERNAME_HEADER, username);
        request.addHeader(JwtAuthenticationFilter.ROLE_HEADER, role);
        if (gatewayToken != null) {
            request.addHeader(JwtAuthenticationFilter.GATEWAY_TOKEN_HEADER, gatewayToken);
        }
        return request;
    }

    private static void run(JwtAuthenticationFilter filter, MockHttpServletRequest request) {
        try {
            filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static AuthUser currentUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthUser user)) {
            return null;
        }
        return user;
    }
}
