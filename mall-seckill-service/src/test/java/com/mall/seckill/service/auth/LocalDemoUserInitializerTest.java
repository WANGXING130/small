package com.mall.seckill.service.auth;

import com.mall.seckill.service.auth.repository.AppUserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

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
    private AppUserRepository userRepository;
    @Mock
    private PasswordEncoder passwordEncoder;

    private LocalDemoUserInitializer initializer;

    @BeforeEach
    void setUp() {
        initializer = new LocalDemoUserInitializer(userRepository, passwordEncoder);
    }

    @Test
    void shouldCreateMissingDemoButKeepExistingAdmin() {
        when(userRepository.countByUsername("demo")).thenReturn(0);
        when(userRepository.countByUsername("admin")).thenReturn(1);
        when(passwordEncoder.encode("demo123")).thenReturn("hash");

        initializer.run(null);

        verify(userRepository).insert(1L, "demo", "hash", "USER");
        verify(userRepository, never()).insert(eq(1000L), anyString(), anyString(), eq("ADMIN"));
    }

    @Test
    void shouldNotResetExistingAccounts() {
        when(userRepository.countByUsername(anyString())).thenReturn(1);

        initializer.run(null);

        verifyNoInteractions(passwordEncoder);
        verify(userRepository, never()).insert(anyLong(), anyString(), anyString(), anyString());
    }
}
