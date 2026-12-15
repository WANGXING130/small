package com.mall.seckill.service.auth;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class InternalTokenFilterTest {

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldAuthenticateInternalPathWithMatchingToken() throws Exception {
        InternalTokenFilter filter = new InternalTokenFilter("internal-secret");
        MockHttpServletRequest request = new MockHttpServletRequest("GET",
                "/internal/commerce/seckill/allocations/1");
        request.addHeader(InternalTokenFilter.HEADER, "internal-secret");
        AtomicBoolean called = new AtomicBoolean(false);
        FilterChain chain = (req, resp) -> called.set(true);

        filter.doFilter(request, new MockHttpServletResponse(), chain);

        assertThat(called).isTrue();
        assertThat(SecurityContextHolder.getContext().getAuthentication())
                .isNotNull()
                .satisfies(auth -> assertThat(auth.getAuthorities())
                        .extracting("authority")
                        .containsExactly("ROLE_INTERNAL"));
    }

    @Test
    void shouldNotAuthenticateWithWrongTokenOrWhenTokenBlank() throws Exception {
        MockHttpServletRequest wrong = new MockHttpServletRequest("GET",
                "/internal/commerce/seckill/allocations/1");
        wrong.addHeader(InternalTokenFilter.HEADER, "wrong");
        new InternalTokenFilter("internal-secret").doFilter(wrong,
                new MockHttpServletResponse(), (req, resp) -> { });
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();

        MockHttpServletRequest blank = new MockHttpServletRequest("GET",
                "/internal/commerce/seckill/allocations/1");
        blank.addHeader(InternalTokenFilter.HEADER, "anything");
        new InternalTokenFilter("").doFilter(blank,
                new MockHttpServletResponse(), (req, resp) -> { });
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }
}
