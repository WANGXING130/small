package com.mall.seckill.core.repository;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SeckillRefundTaskRepositoryTest {

    @Test
    void shouldTruncateLongErrorBeforePersisting() {
        String error = "REDIS_ERROR: " + "x".repeat(500);

        String truncated = SeckillRefundTaskRepository.truncateError(error);

        assertThat(truncated).hasSize(240);
        assertThat(truncated).startsWith("REDIS_ERROR: ");
    }

    @Test
    void shouldKeepShortErrorAndNull() {
        assertThat(SeckillRefundTaskRepository.truncateError("LOCK_BUSY")).isEqualTo("LOCK_BUSY");
        assertThat(SeckillRefundTaskRepository.truncateError(null)).isNull();
    }
}
