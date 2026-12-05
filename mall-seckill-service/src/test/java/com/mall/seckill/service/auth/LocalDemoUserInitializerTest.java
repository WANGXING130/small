package com.mall.seckill.service.auth;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LocalDemoUserInitializerTest {

    @Mock
    private JdbcTemplate jdbc;
    @Mock
    private PasswordEncoder passwordEncoder;

    private LocalDemoUserInitializer initializer;

    @BeforeEach
    void setUp() {
        initializer = new LocalDemoUserInitializer(jdbc, passwordEncoder);
    }

    @Test
    void shouldCreateMissingDemoButKeepExistingAdmin() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), eq("demo"))).thenReturn(0);
        when(jdbc.queryForObject(anyString(), eq(Integer.class), eq("admin"))).thenReturn(1);
        when(passwordEncoder.encode("demo123")).thenReturn("hash");

        initializer.run(null);

        verify(jdbc).update(anyString(), eq(1L), eq("demo"), eq("hash"), eq("USER"));
        verify(jdbc, never()).update(anyString(), eq(1000L), eq("admin"), anyString(), eq("ADMIN"));
    }

    @Test
    void shouldNotResetExistingAccounts() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), anyString())).thenReturn(1);

        initializer.run(null);

        verifyNoInteractions(passwordEncoder);
        verify(jdbc, never()).update(anyString(), anyLong(), anyString(), anyString(), anyString());
    }
}
