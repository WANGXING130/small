package com.mall.seckill.core.redis;

import com.mall.seckill.core.properties.SeckillProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RedisDistributedLockTest {

    @Mock
    private LockRedisClient lockRedis;

    private final SeckillProperties properties = new SeckillProperties();
    private RedisDistributedLock lock;

    @BeforeEach
    void setUp() {
        lock = new RedisDistributedLock(lockRedis, properties);
    }

    @Test
    void shouldUseDedicatedRedisWithConfiguredLease() {
        when(lockRedis.tryLock("lock-key", "token", Duration.ofMillis(15000))).thenReturn(true);

        assertThat(lock.tryLock("lock-key", "token")).isTrue();
        lock.unlock("lock-key", "token");

        verify(lockRedis).tryLock("lock-key", "token", Duration.ofMillis(15000));
        verify(lockRedis).unlock("lock-key", "token");
    }

    @Test
    void shouldBypassWhenLockDisabled() {
        properties.getLock().setEnabled(false);

        assertThat(lock.tryLock("lock-key", "token")).isTrue();
        lock.unlock("lock-key", "token");

        verifyNoInteractions(lockRedis);
    }
}
