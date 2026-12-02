package com.mall.seckill.service.web;

import com.mall.common.api.Result;
import com.mall.common.error.ErrorCode;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.http.ResponseEntity;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void shouldMapDeadlockToRetryableConflict() {
        ResponseEntity<Result<Void>> response = handler.handleLockConflict(
                new DeadlockLoserDataAccessException("deadlock", null));

        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo(ErrorCode.CONCURRENT_CONFLICT.getCode());
    }

    @Test
    void shouldMapLockWaitTimeoutToRetryableConflict() {
        ResponseEntity<Result<Void>> response = handler.handleLockConflict(
                new CannotAcquireLockException("lock wait timeout"));

        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo(ErrorCode.CONCURRENT_CONFLICT.getCode());
    }
}
